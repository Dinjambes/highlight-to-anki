package com.koboanki.sync

import com.koboanki.sync.data.HighlightsPayload
import com.koboanki.sync.data.ProtocolConstants
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ProtocolModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun parsesExactKoboGoPayloadFormat() {
        val raw = """
            {
              "device": "kobo",
              "highlights": [
                {
                  "text": "madrugar",
                  "annotation": "",
                  "context": "El pastor tuvo que madrugar para cruzar el desierto",
                  "book_title": "El Alquimista",
                  "created_at": "2026-12-03T14:20:00Z"
                }
              ]
            }
        """.trimIndent()

        val payload = json.decodeFromString<HighlightsPayload>(raw)
        assertEquals(ProtocolConstants.DEVICE_KOBO, payload.device)
        assertEquals(1, payload.highlights.size)
        assertEquals("madrugar", payload.highlights[0].text)
        assertEquals("", payload.highlights[0].annotation)
        assertEquals("El pastor tuvo que madrugar para cruzar el desierto", payload.highlights[0].context)
        assertEquals("El Alquimista", payload.highlights[0].bookTitle)
        assertEquals("2026-12-03T14:20:00Z", payload.highlights[0].createdAt)
    }

    @Test
    fun defaultsContextToEmptyWhenOmitted() {
        val raw = """{"device":"kobo","highlights":[{"text":"solía","book_title":"Libro"}]}"""
        val payload = json.decodeFromString<HighlightsPayload>(raw)
        assertEquals("", payload.highlights[0].context)
    }
}
