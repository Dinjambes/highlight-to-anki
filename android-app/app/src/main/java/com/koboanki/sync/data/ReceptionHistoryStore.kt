package com.koboanki.sync.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
enum class SyncStatus {
    SYNCED,
    UNSYNCED,
}

/**
 * Persisted record representing one highlight batch received from Kobo (or test data).
 */
@Serializable
data class ReceptionRecord(
    val id: String = UUID.randomUUID().toString(),
    val receivedAtMillis: Long = System.currentTimeMillis(),
    val device: String = ProtocolConstants.DEVICE_KOBO,
    val sourceIp: String = "",
    val highlights: List<HighlightItem> = emptyList(),
    val status: SyncStatus = SyncStatus.UNSYNCED,
    val statusMessage: String = "Pending AnkiDroid sync",
    val addedCount: Int = 0,
    val duplicateCount: Int = 0,
) {
    /**
     * Distinct non-blank book titles included in this batch, for display on history cards.
     */
    val bookTitles: List<String>
        get() = highlights.map { it.bookTitle.ifBlank { "Unknown Book" } }.distinct()
}

/**
 * Durable local inbox and reception history persisted atomically to JSON.
 *
 * Batches are saved here *before* replying HTTP 200 OK to Kobo, ensuring no
 * received highlights are ever lost even if AnkiDroid sync fails or is deferred.
 */
class ReceptionHistoryStore(
    private val storageFile: File,
) {
    private val lock = Any()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _records = MutableStateFlow(loadFromDisk())
    val records: StateFlow<List<ReceptionRecord>> = _records.asStateFlow()

    fun addBatch(
        payload: HighlightsPayload,
        sourceIp: String,
    ): ReceptionRecord {
        val record = ReceptionRecord(
            device = payload.device.ifBlank { ProtocolConstants.DEVICE_KOBO },
            sourceIp = sourceIp,
            highlights = payload.highlights,
            status = SyncStatus.UNSYNCED,
            statusMessage = "Received — waiting to sync to AnkiDroid",
        )
        synchronized(lock) {
            val updated = listOf(record) + _records.value
            persistAndEmit(updated)
        }
        return record
    }

    fun getById(id: String): ReceptionRecord? = _records.value.firstOrNull { it.id == id }

    fun markSynced(id: String, addedCount: Int, duplicateCount: Int, message: String) {
        updateRecord(id) {
            it.copy(
                status = SyncStatus.SYNCED,
                statusMessage = message,
                addedCount = addedCount,
                duplicateCount = duplicateCount,
            )
        }
    }

    fun markUnsynced(id: String, reason: String) {
        updateRecord(id) {
            it.copy(
                status = SyncStatus.UNSYNCED,
                statusMessage = reason,
            )
        }
    }

    fun deleteRecord(id: String) {
        synchronized(lock) {
            persistAndEmit(_records.value.filterNot { it.id == id })
        }
    }

    fun clearAll() {
        synchronized(lock) {
            persistAndEmit(emptyList())
        }
    }

    private fun updateRecord(id: String, transform: (ReceptionRecord) -> ReceptionRecord) {
        synchronized(lock) {
            val updated = _records.value.map { record ->
                if (record.id == id) transform(record) else record
            }
            persistAndEmit(updated)
        }
    }

    private fun loadFromDisk(): List<ReceptionRecord> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ReceptionRecord>>(storageFile.readText())
        }.getOrDefault(emptyList())
    }

    private fun persistAndEmit(list: List<ReceptionRecord>) {
        storageFile.parentFile?.mkdirs()
        val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tempFile.writeText(json.encodeToString(list))
        if (!tempFile.renameTo(storageFile)) {
            storageFile.writeText(tempFile.readText())
            tempFile.delete()
        }
        _records.value = list
    }
}
