package com.koboanki.sync.llm

import com.koboanki.sync.anki.EnrichedHighlight
import com.koboanki.sync.anki.HighlightEnricher
import com.koboanki.sync.data.AnkiSyncSettings
import com.koboanki.sync.data.HighlightItem
import com.koboanki.sync.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Carries a clean, user-facing failure reason (e.g. Worker overloaded,
 * per-device rate limit reached, missing/invalid Gemini API key) so the batch
 * stays saved as Unsynced in ReceptionHistoryStore for one-tap retry.
 */
class LlmEnrichmentException(
    message: String,
    val status: LlmServiceStatus? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Production [HighlightEnricher] that chunks highlights into manageable batches
 * and translates them using either:
 *  - [TranslationMode.SIMPLE_WORKER]: shared Cloudflare Worker (`POST /translate`)
 *  - [TranslationMode.ADVANCED_GEMINI_KEY]: direct Google Gemini API (`generateContent`)
 */
class GeminiTranslationEnricher(
    private val settingsStore: SettingsStore,
    private val secureKeyStore: SecureKeyStore,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
) : HighlightEnricher {

    override suspend fun enrich(
        highlights: List<HighlightItem>,
        onChunkProgress: (chunkIndex: Int, totalChunks: Int, chunkStart: Int, chunkEnd: Int, totalItems: Int) -> Unit,
    ): List<EnrichedHighlight> =
        withContext(Dispatchers.IO) {
            if (highlights.isEmpty()) return@withContext emptyList()

            val settings = settingsStore.settings.value
            val effectiveBatchSize = batchSize.coerceAtLeast(1)
            val chunks = highlights.chunked(effectiveBatchSize)
            val results = mutableListOf<EnrichedHighlight>()

            chunks.forEachIndexed { chunkIdx, chunk ->
                val start = chunkIdx * effectiveBatchSize
                val end = start + chunk.size
                onChunkProgress(chunkIdx, chunks.size, start, end, highlights.size)

                val enrichedChunk = when (settings.translationMode) {
                    TranslationMode.SIMPLE_WORKER -> translateViaWorker(settings, chunk)
                    TranslationMode.ADVANCED_GEMINI_KEY -> translateDirectViaGemini(settings, chunk)
                }
                results.addAll(enrichedChunk)
            }
            results
        }

    private fun translateViaWorker(
        settings: AnkiSyncSettings,
        chunk: List<HighlightItem>,
    ): List<EnrichedHighlight> {
        val baseUrl = GeminiModelCatalog.DEFAULT_WORKER_URL.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            throw LlmEnrichmentException(
                "Built-in translation service is not configured in this build — switch to Advanced mode with your own Gemini API key.",
                status = LlmServiceStatus.NotConfigured("Translation service not configured in this build"),
            )
        }
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            throw LlmEnrichmentException(
                "Built-in translation service URL is invalid in this build — switch to Advanced mode with your own Gemini API key.",
                status = LlmServiceStatus.NotConfigured("Invalid translation service URL"),
            )
        }

        val deviceId = secureKeyStore.getOrCreateDeviceId()
        val requestJson = TranslationPrompt.buildWorkerRequestJson(
            highlightLanguage = settings.highlightLanguage,
            targetLanguage = settings.targetLanguage,
            normalizeToBaseForm = settings.normalizeToBaseForm,
            highlights = chunk,
        )
        val response = postJson(
            endpoint = "$baseUrl/translate",
            bodyJson = requestJson,
            headers = mapOf("X-Device-Id" to deviceId),
        )

        if (response.statusCode != 200) {
            val parsedStatus = LlmStatusParser.parseWorkerResponse(
                statusCode = response.statusCode,
                body = response.body,
                retryAfterHeader = response.retryAfter,
            )
            throw LlmEnrichmentException(
                message = formatUserMessage(parsedStatus),
                status = parsedStatus,
            )
        }

        return try {
            TranslationPrompt.parseWorkerTranslateResponse(response.body, chunk)
        } catch (e: Exception) {
            throw LlmEnrichmentException(
                "Invalid translation response from Worker: ${e.message ?: "malformed JSON"}",
                cause = e,
            )
        }
    }

    private fun translateDirectViaGemini(
        settings: AnkiSyncSettings,
        chunk: List<HighlightItem>,
    ): List<EnrichedHighlight> {
        val apiKey = secureKeyStore.getGeminiApiKey()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            throw LlmEnrichmentException(
                "Gemini API key missing — add it in Anki Setup or switch to Simple mode.",
                status = LlmServiceStatus.InvalidApiKey("Missing API key"),
            )
        }

        val model = settings.geminiModel
            .trim()
            .removePrefix("models/")
            .ifBlank { GeminiModelCatalog.DEFAULT_MODEL_ID }
        val encodedModel = URLEncoder.encode(model, "UTF-8")
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent"

        val geminiRequestJson = TranslationPrompt.buildGeminiGenerateContentJson(
            highlightLanguage = settings.highlightLanguage,
            targetLanguage = settings.targetLanguage,
            normalizeToBaseForm = settings.normalizeToBaseForm,
            highlights = chunk,
            customPrompt = settings.customSystemPrompt,
        )
        val response = postJson(
            endpoint = endpoint,
            bodyJson = geminiRequestJson,
            headers = mapOf("x-goog-api-key" to apiKey),
        )

        when (response.statusCode) {
            200 -> Unit
            400, 401, 403 -> throw LlmEnrichmentException(
                "Gemini API rejected the key or model \"$model\" (HTTP ${response.statusCode}). Check Anki Setup.",
                status = LlmServiceStatus.InvalidApiKey("HTTP ${response.statusCode}"),
            )

            404 -> throw LlmEnrichmentException(
                "Gemini model \"$model\" was not found (HTTP 404). Pick another model in Anki Setup.",
            )

            429 -> throw LlmEnrichmentException(
                "Gemini API rate limit reached (HTTP 429). Retry shortly in History.",
                status = LlmServiceStatus.RateLimited("Gemini API rate limit reached"),
            )

            503 -> throw LlmEnrichmentException(
                "Gemini API is temporarily overloaded (HTTP 503). Retry shortly in History.",
                status = LlmServiceStatus.Overloaded("Gemini API overloaded"),
            )

            else -> throw LlmEnrichmentException(
                "Gemini API returned HTTP ${response.statusCode}. Retry shortly in History.",
            )
        }

        return try {
            TranslationPrompt.parseGeminiGenerateContentResponse(response.body, chunk)
        } catch (e: Exception) {
            throw LlmEnrichmentException(
                "Could not parse Gemini translation JSON: ${e.message ?: "malformed output"}",
                cause = e,
            )
        }
    }

    private data class HttpPostResult(
        val statusCode: Int,
        val body: String,
        val retryAfter: String?,
    )

    private fun postJson(
        endpoint: String,
        bodyJson: String,
        headers: Map<String, String>,
    ): HttpPostResult {
        try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                for ((k, v) in headers) {
                    setRequestProperty(k, v)
                }
            }
            try {
                conn.outputStream.use { out ->
                    out.write(bodyJson.toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return HttpPostResult(
                    statusCode = code,
                    body = body,
                    retryAfter = conn.getHeaderField("Retry-After"),
                )
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            throw LlmEnrichmentException(
                "Translation network error: ${e.message ?: "offline or TLS handshake failed"}",
                cause = e,
            )
        }
    }

    private fun formatUserMessage(status: LlmServiceStatus): String {
        return when (status) {
            is LlmServiceStatus.Overloaded -> {
                val hint = status.retryAfterSeconds?.let { " (~${LlmStatusParser.formatDuration(it)})" }.orEmpty()
                "Translation service overloaded$hint: ${status.message}"
            }

            is LlmServiceStatus.RateLimited -> {
                val hint = status.retryAfterSeconds?.let { " (retry in ${LlmStatusParser.formatDuration(it)})" }.orEmpty()
                "Rate limit reached$hint: ${status.message}"
            }

            is LlmServiceStatus.NotConfigured -> status.message
            is LlmServiceStatus.InvalidApiKey -> status.message
            is LlmServiceStatus.NotImplemented -> "Translation endpoint is not implemented on the server yet (HTTP 501)."
            is LlmServiceStatus.Error -> status.message
            else -> "Translation failed."
        }
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 12
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 45_000
    }
}
