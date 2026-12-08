package com.koboanki.sync

import com.koboanki.sync.data.HighlightItem
import com.koboanki.sync.llm.TranslationPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationPromptTest {

    @Test
    fun cleansLeadingAndTrailingPunctuation() {
        assertEquals("bajo", TranslationPrompt.cleanHighlightPunctuation("bajo."))
        assertEquals("vago", TranslationPrompt.cleanHighlightPunctuation("¡vago!"))
        assertEquals("casa", TranslationPrompt.cleanHighlightPunctuation("«casa»,"))
        assertEquals("aprovechar el tiempo", TranslationPrompt.cleanHighlightPunctuation("  aprovechar el tiempo; "))
    }

    @Test
    fun buildsGeminiPromptWithContextAndStructuredSchema() {
        val raw = TranslationPrompt.buildGeminiGenerateContentJson(
            highlightLanguage = "Spanish",
            targetLanguage = "French",
            normalizeToBaseForm = true,
            highlights = listOf(
                HighlightItem(
                    text = "bajo.",
                    context = "cambiando las cuerdas de su bajo. Ethan era el batería",
                    bookTitle = "Short Stories",
                ),
            ),
        )

        assertTrue(raw.contains("\"responseMimeType\":\"application/json\""))
        assertTrue(raw.contains("\"maxOutputTokens\":256"))
        assertTrue(raw.contains("\"responseSchema\""))
        assertTrue(raw.contains("\"example_sentence\""))
        assertTrue(raw.contains("\"example_translation\""))
        assertTrue(raw.contains("cambiando las cuerdas de su bajo."))
        assertTrue(raw.contains("Spanish"))
        assertTrue(raw.contains("French"))
    }

    @Test
    fun parsesOutOfOrderGeminiResponseWithCodeFences() {
        val originals = listOf(
            HighlightItem(text = "bajo.", bookTitle = "Book"),
            HighlightItem(text = "solía", bookTitle = "Book"),
        )
        val innerJson = """
            ```json
            [
              {
                "index": 1,
                "word": "soler",
                "translation": "avoir l'habitude de",
                "definition": "Faire quelque chose habituellement.",
                "example_sentence": "Suelo caminar por la mañana.",
                "example_translation": "J'ai l'habitude de marcher le matin."
              },
              {
                "index": 0,
                "word": "el bajo",
                "translation": "la basse",
                "definition": "Instrument de musique à cordes graves.",
                "example_sentence": "Ella toca el bajo muy bien.",
                "example_translation": "Elle joue très bien de la basse."
              }
            ]
            ```
        """.trimIndent()
        val escaped = innerJson
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
        val envelope = """{"candidates":[{"content":{"parts":[{"text":"$escaped"}]}}]}"""

        val enriched = TranslationPrompt.parseGeminiGenerateContentResponse(envelope, originals)
        assertEquals(2, enriched.size)
        assertEquals("el bajo", enriched[0].displayWord)
        assertEquals("la basse", enriched[0].translation)
        assertEquals("Ella toca el bajo muy bien.", enriched[0].exampleSentence)
        assertEquals("Elle joue très bien de la basse.", enriched[0].exampleTranslation)

        assertEquals("soler", enriched[1].displayWord)
        assertEquals("avoir l'habitude de", enriched[1].translation)
    }

    @Test
    fun resolvesCustomPromptPlaceholdersAndAppendsSafetyFooterOnlyWhenCustomized() {
        val custom = "Translate {{highlight_language}} to informal {{target_language}}.\n{{normalization_rule}}"
        val resolvedCustom = TranslationPrompt.resolveSystemInstruction(
            highlightLanguage = "Spanish",
            targetLanguage = "French",
            normalizeToBaseForm = false,
            customTemplate = custom,
        )
        assertTrue(resolvedCustom.contains("Translate Spanish to informal French."))
        assertTrue(resolvedCustom.contains("keep the exact highlighted form"))
        assertTrue(resolvedCustom.contains("matching the JSON schema"))

        val resolvedDefault = TranslationPrompt.resolveSystemInstruction(
            highlightLanguage = "Spanish",
            targetLanguage = "French",
            normalizeToBaseForm = true,
            customTemplate = TranslationPrompt.DEFAULT_PROMPT_TEMPLATE,
        )
        assertTrue(resolvedDefault.contains("accurate bilingual dictionary"))
        assertFalse(resolvedDefault.contains("matching the JSON schema"))
    }

    @Test
    fun buildsBoundedWorkerRequestWithoutCustomPromptAndParsesResponse() {
        val longText = "a".repeat(200)
        val reqJson = TranslationPrompt.buildWorkerRequestJson(
            highlightLanguage = "Spanish",
            targetLanguage = "French",
            normalizeToBaseForm = true,
            highlights = listOf(HighlightItem(text = longText, context = "b".repeat(400))),
        )
        assertFalse(reqJson.contains("custom_prompt"))
        assertFalse(reqJson.contains("systemInstruction"))
        assertFalse(reqJson.contains("a".repeat(121)))
        assertFalse(reqJson.contains("b".repeat(261)))

        val respJson = """
            {
              "model": "gemini-3.5-flash-lite",
              "items": [
                {
                  "index": 0,
                  "word": "madrugar",
                  "translation": "se lever tôt",
                  "definition": "Se réveiller tôt le matin.",
                  "example_sentence": "Debo madrugar mañana.",
                  "example_translation": "Je dois me lever tôt demain."
                }
              ]
            }
        """.trimIndent()
        val parsed = TranslationPrompt.parseWorkerTranslateResponse(
            respJson,
            listOf(HighlightItem(text = "madrugar")),
        )
        assertEquals(1, parsed.size)
        assertEquals("se lever tôt", parsed[0].translation)
        assertEquals("Je dois me lever tôt demain.", parsed[0].exampleTranslation)
    }
}
