package com.koboanki.sync

import com.koboanki.sync.data.HighlightItem
import com.koboanki.sync.data.HighlightsPayload
import com.koboanki.sync.data.ReceptionHistoryStore
import com.koboanki.sync.data.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReceptionHistoryStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun persistsBatchesAndStatusTransitionsAcrossReloads() {
        val file = File(tempFolder.root, "history.json")
        val store = ReceptionHistoryStore(file)

        val record = store.addBatch(
            payload = HighlightsPayload(
                device = "kobo",
                highlights = listOf(
                    HighlightItem(text = "madrugar", bookTitle = "El Alquimista"),
                ),
            ),
            sourceIp = "192.168.1.50",
        )
        assertEquals(SyncStatus.UNSYNCED, store.records.value.first().status)

        store.markSynced(record.id, addedCount = 1, duplicateCount = 0, message = "Added 1 card")

        // Reload from disk to verify atomic persistence.
        val reloaded = ReceptionHistoryStore(file)
        assertEquals(1, reloaded.records.value.size)
        val loaded = reloaded.records.value.first()
        assertEquals(SyncStatus.SYNCED, loaded.status)
        assertEquals(1, loaded.addedCount)
        assertEquals("Added 1 card", loaded.statusMessage)
    }
}
