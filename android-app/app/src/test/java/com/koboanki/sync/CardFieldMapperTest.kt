package com.koboanki.sync

import com.koboanki.sync.anki.AnkiFieldSource
import com.koboanki.sync.anki.CardFieldMapper
import com.koboanki.sync.anki.EnrichedHighlight
import com.koboanki.sync.data.HighlightItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardFieldMapperTest {

    @Test
    fun mapsOrderedFieldsIncludingExampleTranslationAndBuildsTags() {
        val fieldNames = listOf("Word", "Context", "Translation", "Example", "ExampleTranslation", "Annotation", "Book")
        val mappings = mapOf(
            "Word" to AnkiFieldSource.WORD,
            "Context" to AnkiFieldSource.CONTEXT,
            "Translation" to AnkiFieldSource.TRANSLATION,
            "Example" to AnkiFieldSource.EXAMPLE_SENTENCE,
            "ExampleTranslation" to AnkiFieldSource.EXAMPLE_TRANSLATION,
            "Annotation" to AnkiFieldSource.ANNOTATION,
            "Book" to AnkiFieldSource.BOOK_TITLE,
        )
        val item = EnrichedHighlight(
            highlight = HighlightItem(
                text = " madrugar ",
                annotation = "wake up early",
                context = "tuvo que madrugar hoy",
                bookTitle = "El Alquimista",
                createdAt = "2026-12-03T14:20:00Z",
            ),
            translation = "se lever tôt",
            exampleSentence = "Mañana tengo que madrugar.",
            exampleTranslation = "Demain je dois me lever tôt.",
        )

        val fields = CardFieldMapper.buildFieldArray(fieldNames, mappings, item)
        assertArrayEquals(
            arrayOf(
                "madrugar",
                "tuvo que madrugar hoy",
                "se lever tôt",
                "Mañana tengo que madrugar.",
                "Demain je dois me lever tôt.",
                "wake up early",
                "El Alquimista",
            ),
            fields,
        )

        val key = CardFieldMapper.resolveFirstFieldKey(fieldNames, mappings, item.highlight)
        assertEquals("madrugar", key)

        val punctuatedKey = CardFieldMapper.resolveFirstFieldKey(
            fieldNames,
            mappings,
            HighlightItem(text = "¡bajo!."),
        )
        assertEquals("bajo", punctuatedKey)

        val tags = CardFieldMapper.buildTags(item.highlight)
        assertTrue(tags.contains("kobo-sync"))
        assertTrue(tags.contains("book::El_Alquimista"))
    }

    @Test
    fun guessesFieldNamesAndFormatsLanguageAgnosticLabels() {
        assertEquals(AnkiFieldSource.EXAMPLE_SENTENCE, AnkiFieldSource.guessForFieldName("Example", 3))
        assertEquals(AnkiFieldSource.EXAMPLE_TRANSLATION, AnkiFieldSource.guessForFieldName("ExampleTranslation", 4))
        assertEquals(AnkiFieldSource.EXAMPLE_TRANSLATION, AnkiFieldSource.guessForFieldName("Example Translation", 4))
        assertEquals(AnkiFieldSource.TRANSLATION, AnkiFieldSource.guessForFieldName("Translation", 2))

        assertEquals("Highlight text (Japanese)", AnkiFieldSource.WORD.displayLabel("Japanese", "English"))
        assertEquals(
            "Example translation (English)",
            AnkiFieldSource.EXAMPLE_TRANSLATION.displayLabel("Japanese", "English"),
        )
    }

    @Test
    fun fallsBackToHighlightTextWhenSortFieldMappedToBlankSource() {
        val fieldNames = listOf("Front", "Back")
        val mappings = mapOf(
            "Front" to AnkiFieldSource.UNUSED,
            "Back" to AnkiFieldSource.BOOK_TITLE,
        )
        val item = EnrichedHighlight(
            highlight = HighlightItem(text = "estirpe", bookTitle = "Cien años de soledad"),
        )

        val fields = CardFieldMapper.buildFieldArray(fieldNames, mappings, item)
        assertArrayEquals(arrayOf("estirpe", "Cien años de soledad"), fields)
    }
}
