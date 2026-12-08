package com.koboanki.sync.llm

import com.koboanki.sync.anki.EnrichedHighlight
import com.koboanki.sync.data.HighlightItem
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
data class PromptHighlightInput(
    val index: Int,
    val text: String,
    val context: String = "",
    val annotation: String = "",
    @SerialName("book_title") val bookTitle: String = "",
)

@Serializable
data class WorkerTranslateRequest(
    @SerialName("highlight_language") val highlightLanguage: String,
    @SerialName("target_language") val targetLanguage: String,
    @SerialName("normalize_to_base_form") val normalizeToBaseForm: Boolean,
    val highlights: List<PromptHighlightInput>,
)

@Serializable
data class TranslatedCardItem(
    val index: Int = -1,
    val word: String = "",
    val translation: String = "",
    val definition: String = "",
    @SerialName("example_sentence") val exampleSentence: String = "",
    @SerialName("example_translation") val exampleTranslation: String = "",
)

@Serializable
data class WorkerTranslateResponse(
    val model: String = "",
    val items: List<TranslatedCardItem> = emptyList(),
)

@Serializable
private data class GeminiEnvelopeDto(
    val candidates: List<GeminiCandidateDto> = emptyList(),
)

@Serializable
private data class GeminiCandidateDto(
    val content: GeminiContentDto? = null,
)

@Serializable
private data class GeminiContentDto(
    val parts: List<GeminiPartDto> = emptyList(),
)

@Serializable
private data class GeminiPartDto(
    val text: String = "",
)

/**
 * Single source of truth for building the Gemini `generateContent` prompt/schema
 * and parsing its structured JSON response.
 *
 * Used identically for both Simple mode (forwarded transparently through the
 * Cloudflare Worker bridge) and Advanced mode (sent directly to Google Gemini).
 */
object TranslationPrompt {

    const val PLACEHOLDER_HIGHLIGHT_LANG = "{{highlight_language}}"
    const val PLACEHOLDER_TARGET_LANG = "{{target_language}}"
    const val PLACEHOLDER_NORMALIZATION_RULE = "{{normalization_rule}}"
    const val MAX_CUSTOM_PROMPT_LENGTH = 2000

    // Matches the server-side validation caps on the shared Cloudflare Worker.
    private const val WORKER_MAX_LANG_LEN = 40
    private const val WORKER_MAX_TEXT_LEN = 120
    private const val WORKER_MAX_CONTEXT_LEN = 260
    private const val WORKER_MAX_ANNOTATION_LEN = 200
    private const val WORKER_MAX_TITLE_LEN = 160
    private const val DIRECT_MIN_OUTPUT_TOKENS = 256
    private const val DIRECT_TOKENS_PER_HIGHLIGHT = 200
    private const val DIRECT_MAX_OUTPUT_TOKENS = 4096

    /**
     * Built-in editable prompt template displayed in Anki Setup -> Advanced.
     */
    val DEFAULT_PROMPT_TEMPLATE: String = listOf(
        "You are an accurate bilingual dictionary and Anki flashcard creator translating from $PLACEHOLDER_HIGHLIGHT_LANG into $PLACEHOLDER_TARGET_LANG.",
        "For each item in the input JSON array:",
        "1. Use `context` (surrounding words from the book) and `annotation` (if any) to pick the exact meaning of `text` as used in context.",
        PLACEHOLDER_NORMALIZATION_RULE,
        "2. Set `translation` to the natural, concise $PLACEHOLDER_TARGET_LANG translation matching that exact contextual sense.",
        "3. Set `definition` to a brief, clear one-sentence definition in $PLACEHOLDER_TARGET_LANG explaining that contextual sense.",
        "4. Set `example_sentence` to a fresh, natural, everyday random sentence in $PLACEHOLDER_HIGHLIGHT_LANG using the word/phrase with the SAME contextual meaning (do not copy the book snippet verbatim).",
        "5. Set `example_translation` to the natural $PLACEHOLDER_TARGET_LANG translation of `example_sentence`.",
        "6. Preserve each item's exact `index`. Output plain text only (no markdown, bolding, asterisks, or bullet points) so every field can be inserted directly into Anki.",
    ).joinToString("\n")

    private const val SCHEMA_SAFETY_FOOTER =
        "Preserve each item's exact `index` and output plain text only matching the JSON schema."

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val leadingPunctuation = Regex("^[\\p{Punct}¡¿«»“”‘’—–…\\s]+")
    private val trailingPunctuation = Regex("[\\p{Punct}¡¿«»“”‘’—–…\\s]+$")

    /**
     * Strips stray leading/trailing punctuation picked up by e-reader highlights
     * (e.g. "bajo." -> "bajo", "¡vago!" -> "vago"). Falls back to trimmed text
     * if stripping would leave an empty string.
     */
    fun cleanHighlightPunctuation(raw: String): String {
        val trimmed = raw.trim()
        val stripped = trimmed
            .replace(leadingPunctuation, "")
            .replace(trailingPunctuation, "")
            .trim()
        return stripped.ifEmpty { trimmed }
    }

    fun toPromptInputs(highlights: List<HighlightItem>): List<PromptHighlightInput> {
        return highlights.mapIndexed { idx, item ->
            PromptHighlightInput(
                index = idx,
                text = item.text.trim(),
                context = item.context.trim(),
                annotation = item.annotation.trim(),
                bookTitle = item.bookTitle.trim(),
            )
        }
    }

    fun resolveSystemInstruction(
        highlightLanguage: String,
        targetLanguage: String,
        normalizeToBaseForm: Boolean,
        customTemplate: String = "",
    ): String {
        val src = highlightLanguage.trim().ifBlank { "Spanish" }
        val dst = targetLanguage.trim().ifBlank { "French" }
        val normalizationRule = if (normalizeToBaseForm) {
            "- Put `word` in its clean dictionary base form with no stray punctuation (e.g. infinitive for verbs, singular with article for nouns when natural in $src; keep multi-word idioms/expressions natural)."
        } else {
            "- For `word`, keep the exact highlighted form but strip stray leading or trailing punctuation."
        }

        val trimmedCustom = customTemplate.trim().take(MAX_CUSTOM_PROMPT_LENGTH)
        val usingCustom = trimmedCustom.isNotEmpty() && trimmedCustom != DEFAULT_PROMPT_TEMPLATE.trim()
        val template = if (usingCustom) trimmedCustom else DEFAULT_PROMPT_TEMPLATE

        val resolved = template
            .replace(PLACEHOLDER_HIGHLIGHT_LANG, src)
            .replace(PLACEHOLDER_TARGET_LANG, dst)
            .replace(PLACEHOLDER_NORMALIZATION_RULE, normalizationRule)

        return if (usingCustom) {
            "$resolved\n\n$SCHEMA_SAFETY_FOOTER"
        } else {
            resolved
        }
    }

    /**
     * Builds the narrow structured JSON payload sent to the shared Cloudflare
     * Worker in Simple (No API Key) mode. Custom prompts are intentionally never
     * sent to the shared Worker (BYOK-only).
     */
    fun buildWorkerRequestJson(
        highlightLanguage: String,
        targetLanguage: String,
        normalizeToBaseForm: Boolean,
        highlights: List<HighlightItem>,
    ): String {
        val bounded = highlights.mapIndexed { idx, item ->
            PromptHighlightInput(
                index = idx,
                text = item.text.trim().take(WORKER_MAX_TEXT_LEN),
                context = item.context.trim().take(WORKER_MAX_CONTEXT_LEN),
                annotation = item.annotation.trim().take(WORKER_MAX_ANNOTATION_LEN),
                bookTitle = item.bookTitle.trim().take(WORKER_MAX_TITLE_LEN),
            )
        }
        val req = WorkerTranslateRequest(
            highlightLanguage = highlightLanguage.trim().ifBlank { "Spanish" }.take(WORKER_MAX_LANG_LEN),
            targetLanguage = targetLanguage.trim().ifBlank { "French" }.take(WORKER_MAX_LANG_LEN),
            normalizeToBaseForm = normalizeToBaseForm,
            highlights = bounded,
        )
        return json.encodeToString(req)
    }

    fun parseWorkerTranslateResponse(
        rawBody: String,
        originals: List<HighlightItem>,
    ): List<EnrichedHighlight> {
        val dto = json.decodeFromString<WorkerTranslateResponse>(rawBody)
        return alignItems(dto.items, originals)
    }

    /**
     * Builds the direct Gemini `generateContent` JSON request body (BYOK mode)
     * with strict `responseMimeType = "application/json"`, `responseSchema`,
     * and a bounded `maxOutputTokens`.
     */
    fun buildGeminiGenerateContentJson(
        highlightLanguage: String,
        targetLanguage: String,
        normalizeToBaseForm: Boolean,
        highlights: List<HighlightItem>,
        customPrompt: String = "",
    ): String {
        val src = highlightLanguage.trim().ifBlank { "Spanish" }
        val inputs = toPromptInputs(highlights)
        val inputsJson = json.encodeToString(inputs)
        val systemInstruction = resolveSystemInstruction(
            highlightLanguage = highlightLanguage,
            targetLanguage = targetLanguage,
            normalizeToBaseForm = normalizeToBaseForm,
            customTemplate = customPrompt,
        )

        val body: JsonObject = buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    add(buildJsonObject { put("text", systemInstruction) })
                }
            }
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            add(
                                buildJsonObject {
                                    put(
                                        "text",
                                        "Translate and create Anki flashcards for these $src highlights:\n$inputsJson",
                                    )
                                },
                            )
                        }
                    },
                )
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.4)
                val tokenCap = (highlights.size.coerceAtLeast(1) * DIRECT_TOKENS_PER_HIGHLIGHT)
                    .coerceIn(DIRECT_MIN_OUTPUT_TOKENS, DIRECT_MAX_OUTPUT_TOKENS)
                put("maxOutputTokens", tokenCap)
                put("responseMimeType", "application/json")
                putJsonObject("responseSchema") {
                    put("type", "ARRAY")
                    putJsonObject("items") {
                        put("type", "OBJECT")
                        putJsonObject("properties") {
                            putJsonObject("index") { put("type", "INTEGER") }
                            putJsonObject("word") { put("type", "STRING") }
                            putJsonObject("translation") { put("type", "STRING") }
                            putJsonObject("definition") { put("type", "STRING") }
                            putJsonObject("example_sentence") { put("type", "STRING") }
                            putJsonObject("example_translation") { put("type", "STRING") }
                        }
                        put(
                            "required",
                            buildJsonArray {
                                add(JsonPrimitive("index"))
                                add(JsonPrimitive("word"))
                                add(JsonPrimitive("translation"))
                                add(JsonPrimitive("definition"))
                                add(JsonPrimitive("example_sentence"))
                                add(JsonPrimitive("example_translation"))
                            },
                        )
                    }
                }
            }
        }
        return json.encodeToString(JsonObject.serializer(), body)
    }

    fun parseGeminiGenerateContentResponse(
        rawBody: String,
        originals: List<HighlightItem>,
    ): List<EnrichedHighlight> {
        val envelope = json.decodeFromString<GeminiEnvelopeDto>(rawBody)
        val combinedText = envelope.candidates.firstOrNull()
            ?.content
            ?.parts
            ?.joinToString("") { it.text }
            ?.trim()
            .orEmpty()

        if (combinedText.isEmpty()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }

        val cleaned = stripMarkdownFences(combinedText)
        val items = json.decodeFromString<List<TranslatedCardItem>>(cleaned)
        return alignItems(items, originals)
    }

    private fun alignItems(
        items: List<TranslatedCardItem>,
        originals: List<HighlightItem>,
    ): List<EnrichedHighlight> {
        val byIndex = mutableMapOf<Int, TranslatedCardItem>()
        items.forEachIndexed { pos, item ->
            val key = if (item.index >= 0) item.index else pos
            byIndex[key] = item
        }

        return originals.mapIndexed { idx, highlight ->
            val match = byIndex[idx]
            val cleanedWord = match?.word?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: cleanHighlightPunctuation(highlight.text)

            EnrichedHighlight(
                highlight = highlight,
                cleanedWord = cleanedWord,
                translation = match?.translation?.trim().orEmpty(),
                definition = match?.definition?.trim().orEmpty(),
                exampleSentence = match?.exampleSentence?.trim().orEmpty(),
                exampleTranslation = match?.exampleTranslation?.trim().orEmpty(),
            )
        }
    }

    internal fun stripMarkdownFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()
    }
}
