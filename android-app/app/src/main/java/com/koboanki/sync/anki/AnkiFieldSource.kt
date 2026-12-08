package com.koboanki.sync.anki

import kotlinx.serialization.Serializable

/**
 * Source values that can be mapped onto any field of the user's chosen
 * AnkiDroid Note Type.
 *
 * Translation, definition, example sentence, and example translation are wired
 * into the mapper now and will be populated by the LLM layer in Step 3.
 */
@Serializable
enum class AnkiFieldSource(val step3Placeholder: Boolean = false) {
    WORD,
    CONTEXT,
    TRANSLATION(step3Placeholder = true),
    DEFINITION(step3Placeholder = true),
    EXAMPLE_SENTENCE(step3Placeholder = true),
    EXAMPLE_TRANSLATION(step3Placeholder = true),
    ANNOTATION,
    BOOK_TITLE,
    CREATED_AT,
    UNUSED,
    ;

    /**
     * Formats a human-readable label using the user's configured highlight and
     * target languages (e.g. "Spanish" -> "French").
     */
    fun displayLabel(highlightLanguage: String, targetLanguage: String): String {
        val src = highlightLanguage.trim().ifBlank { DEFAULT_HIGHLIGHT_LANGUAGE }
        val dst = targetLanguage.trim().ifBlank { DEFAULT_TARGET_LANGUAGE }
        return when (this) {
            WORD -> "Highlight text ($src)"
            CONTEXT -> "Surrounding context (±5 words)"
            TRANSLATION -> "Translation ($dst)"
            DEFINITION -> "Definition ($dst)"
            EXAMPLE_SENTENCE -> "Example sentence ($src)"
            EXAMPLE_TRANSLATION -> "Example translation ($dst)"
            ANNOTATION -> "Kobo annotation / note"
            BOOK_TITLE -> "Book title"
            CREATED_AT -> "Highlight date"
            UNUSED -> "Unused (leave blank)"
        }
    }

    companion object {
        const val DEFAULT_HIGHLIGHT_LANGUAGE = "Spanish"
        const val DEFAULT_TARGET_LANGUAGE = "French"

        /**
         * Picks a sensible default mapping for a given Anki field name so
         * common Note Types (Basic, Kobo Highlight, etc.) work right away.
         */
        fun guessForFieldName(fieldName: String, index: Int): AnkiFieldSource {
            val normalized = fieldName.trim().lowercase()
            val hasExample = normalized.contains("example") || normalized.contains("exemple")
            val hasTrans = normalized.contains("trans") || normalized.contains("trad") ||
                normalized.contains("meaning") || normalized.contains("target")

            return when {
                hasExample && hasTrans -> EXAMPLE_TRANSLATION
                hasExample -> EXAMPLE_SENTENCE
                normalized in setOf("front", "word", "expression", "term", "highlight", "source") -> WORD
                hasTrans || normalized == "back" -> TRANSLATION
                normalized.contains("def") -> DEFINITION
                normalized.contains("context") -> CONTEXT
                normalized.contains("note") || normalized.contains("annot") -> ANNOTATION
                normalized.contains("book") || normalized.contains("title") -> BOOK_TITLE
                normalized.contains("date") || normalized.contains("time") -> CREATED_AT
                index == 0 -> WORD
                index == 1 -> TRANSLATION
                else -> UNUSED
            }
        }
    }
}
