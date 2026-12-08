package com.koboanki.sync.anki

import com.koboanki.sync.data.HighlightItem
import com.koboanki.sync.llm.TranslationPrompt

/**
 * A highlight paired with LLM-generated fields ready to insert into AnkiDroid.
 */
data class EnrichedHighlight(
    val highlight: HighlightItem,
    val cleanedWord: String = "",
    val translation: String = "",
    val definition: String = "",
    val exampleSentence: String = "",
    val exampleTranslation: String = "",
) {
    val displayWord: String
        get() = cleanedWord.trim().ifEmpty { TranslationPrompt.cleanHighlightPunctuation(highlight.text) }
}

/**
 * Maps highlights into ordered AnkiDroid field arrays and sanitized tags.
 */
object CardFieldMapper {

    /**
     * Resolves the sort/duplicate key (field index 0 of the selected Note Type)
     * before calling the LLM so duplicate cards can be skipped upfront.
     */
    fun resolveFirstFieldKey(
        fieldNames: List<String>,
        mappings: Map<String, AnkiFieldSource>,
        highlight: HighlightItem,
    ): String {
        val firstField = fieldNames.firstOrNull() ?: return highlight.text.trim()
        val source = mappings[firstField] ?: AnkiFieldSource.guessForFieldName(firstField, 0)
        val raw = when (source) {
            AnkiFieldSource.WORD -> TranslationPrompt.cleanHighlightPunctuation(highlight.text)
            AnkiFieldSource.CONTEXT -> highlight.context
            AnkiFieldSource.ANNOTATION -> highlight.annotation
            AnkiFieldSource.BOOK_TITLE -> highlight.bookTitle
            AnkiFieldSource.CREATED_AT -> highlight.createdAt
            else -> TranslationPrompt.cleanHighlightPunctuation(highlight.text)
        }
        return raw.trim().ifBlank { TranslationPrompt.cleanHighlightPunctuation(highlight.text) }
    }

    /**
     * Produces a String array matching [fieldNames] order for AddContentApi.addNotes().
     */
    fun buildFieldArray(
        fieldNames: List<String>,
        mappings: Map<String, AnkiFieldSource>,
        item: EnrichedHighlight,
    ): Array<String> {
        return Array(fieldNames.size) { index ->
            val fieldName = fieldNames[index]
            val source = mappings[fieldName] ?: AnkiFieldSource.guessForFieldName(fieldName, index)
            val value = valueForSource(source, item).trim()

            // Anki requires the first field (sort/unique key) to be non-empty.
            if (index == 0 && value.isBlank()) {
                item.displayWord
            } else {
                value
            }
        }
    }

    /**
     * Builds Anki-safe tags (no spaces) identifying the source device and book.
     */
    fun buildTags(highlight: HighlightItem): Set<String> {
        val tags = linkedSetOf("kobo-sync")
        val sanitizedBook = sanitizeTagSegment(highlight.bookTitle)
        if (sanitizedBook.isNotEmpty()) {
            tags.add("book::$sanitizedBook")
        }
        return tags
    }

    private fun valueForSource(source: AnkiFieldSource, item: EnrichedHighlight): String {
        return when (source) {
            AnkiFieldSource.WORD -> item.displayWord
            AnkiFieldSource.CONTEXT -> item.highlight.context
            AnkiFieldSource.TRANSLATION -> item.translation
            AnkiFieldSource.DEFINITION -> item.definition
            AnkiFieldSource.EXAMPLE_SENTENCE -> item.exampleSentence
            AnkiFieldSource.EXAMPLE_TRANSLATION -> item.exampleTranslation
            AnkiFieldSource.ANNOTATION -> item.highlight.annotation
            AnkiFieldSource.BOOK_TITLE -> item.highlight.bookTitle
            AnkiFieldSource.CREATED_AT -> item.highlight.createdAt
            AnkiFieldSource.UNUSED -> ""
        }
    }

    private fun sanitizeTagSegment(raw: String): String {
        return raw.trim()
            .replace(Regex("\\s+"), "_")
            .replace(Regex("[^\\p{L}\\p{N}_\\-]"), "")
            .take(48)
    }
}
