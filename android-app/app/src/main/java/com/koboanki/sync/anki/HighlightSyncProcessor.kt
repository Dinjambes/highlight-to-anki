package com.koboanki.sync.anki

import android.util.Log
import com.koboanki.sync.data.HighlightItem
import com.koboanki.sync.data.ReceptionHistoryStore
import com.koboanki.sync.data.SettingsStore
import com.koboanki.sync.data.SyncStatus
import com.koboanki.sync.llm.LlmEnrichmentException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Snapshot of an in-flight batch sync (used by both auto-sync after reception
 * and manual retry from History).
 */
data class SyncProgress(
    val recordId: String,
    val bookSummary: String,
    val stage: String,
    val fraction: Float? = null,
)

/**
 * Extension point for transforming raw Kobo highlights into enriched cards
 * (target-language translation, definition, example sentence, and example
 * translation via Gemini).
 */
interface HighlightEnricher {
    suspend fun enrich(
        highlights: List<HighlightItem>,
        onChunkProgress: (chunkIndex: Int, totalChunks: Int, chunkStart: Int, chunkEnd: Int, totalItems: Int) -> Unit = { _, _, _, _, _ -> },
    ): List<EnrichedHighlight>
}

/**
 * Pass-through enricher useful for offline/unit testing.
 */
class PassThroughHighlightEnricher : HighlightEnricher {
    override suspend fun enrich(
        highlights: List<HighlightItem>,
        onChunkProgress: (chunkIndex: Int, totalChunks: Int, chunkStart: Int, chunkEnd: Int, totalItems: Int) -> Unit,
    ): List<EnrichedHighlight> {
        return highlights.map { EnrichedHighlight(highlight = it) }
    }
}

sealed class SyncOutcome {
    data class Synced(val addedCount: Int, val duplicateCount: Int, val message: String) : SyncOutcome()
    data class Failed(val reason: String) : SyncOutcome()
}

/**
 * Coordinates duplicate filtering, enrichment, AnkiDroid bulk insertion,
 * DO_SYNC intent dispatch, and ReceptionHistoryStore status updates.
 */
class HighlightSyncProcessor(
    private val ankiClient: AnkiDroidClient,
    private val settingsStore: SettingsStore,
    private val historyStore: ReceptionHistoryStore,
    private val enricher: HighlightEnricher = PassThroughHighlightEnricher(),
) {

    private val _activeProgress = MutableStateFlow<Map<String, SyncProgress>>(emptyMap())
    val activeProgress: StateFlow<Map<String, SyncProgress>> = _activeProgress.asStateFlow()

    private fun reportProgress(recordId: String, bookSummary: String, stage: String, fraction: Float?) {
        _activeProgress.update { current ->
            current + (recordId to SyncProgress(recordId, bookSummary, stage, fraction))
        }
    }

    private fun clearProgress(recordId: String) {
        _activeProgress.update { it - recordId }
    }

    suspend fun syncRecord(recordId: String): SyncOutcome = withContext(Dispatchers.IO) {
        val record = historyStore.getById(recordId)
            ?: return@withContext SyncOutcome.Failed("Record not found")

        if (recordId in _activeProgress.value) {
            return@withContext SyncOutcome.Failed("Sync already in progress for this batch")
        }

        if (record.highlights.isEmpty()) {
            val msg = "Empty batch (0 highlights)"
            historyStore.markSynced(recordId, addedCount = 0, duplicateCount = 0, message = msg)
            return@withContext SyncOutcome.Synced(0, 0, msg)
        }

        if (!ankiClient.isAnkiDroidInstalled()) {
            val reason = "AnkiDroid is not installed on this device"
            historyStore.markUnsynced(recordId, reason)
            return@withContext SyncOutcome.Failed(reason)
        }

        if (!ankiClient.hasDatabasePermission()) {
            val reason = "AnkiDroid permission not granted (open Anki Setup)"
            historyStore.markUnsynced(recordId, reason)
            return@withContext SyncOutcome.Failed(reason)
        }

        val settings = settingsStore.settings.value
        val deckId = settings.deckId
        val modelId = settings.modelId
        if (deckId == null || modelId == null) {
            val reason = "Select a Deck and Note Type in Anki Setup"
            historyStore.markUnsynced(recordId, reason)
            return@withContext SyncOutcome.Failed(reason)
        }

        val bookSummary = record.bookTitles.joinToString(", ").ifBlank { "Kobo Sync" }
        reportProgress(recordId, bookSummary, "Checking duplicates in AnkiDroid...", 0.08f)

        return@withContext try {
            val fieldNames = ankiClient.getFieldNames(modelId)
            if (fieldNames.isEmpty()) {
                val reason = "Selected Note Type no longer exists in AnkiDroid"
                historyStore.markUnsynced(recordId, reason)
                return@withContext SyncOutcome.Failed(reason)
            }

            // Deduplicate both within this batch and against existing AnkiDroid notes
            // BEFORE calling the enricher (saves LLM tokens).
            val candidateKeys = record.highlights.map {
                CardFieldMapper.resolveFirstFieldKey(fieldNames, settings.fieldMappings, it)
            }
            val existingInAnki = ankiClient.findExistingKeys(modelId, candidateKeys.distinct())

            val seenInBatch = mutableSetOf<String>()
            val newHighlights = mutableListOf<HighlightItem>()
            var duplicateCount = 0

            record.highlights.forEachIndexed { idx, highlight ->
                val key = candidateKeys[idx]
                if (key in existingInAnki || !seenInBatch.add(key)) {
                    duplicateCount++
                } else {
                    newHighlights.add(highlight)
                }
            }

            if (newHighlights.isEmpty()) {
                val msg = "Already in AnkiDroid ($duplicateCount duplicate${plural(duplicateCount)} skipped)"
                historyStore.markSynced(recordId, addedCount = 0, duplicateCount = duplicateCount, message = msg)
                return@withContext SyncOutcome.Synced(0, duplicateCount, msg)
            }

            reportProgress(
                recordId,
                bookSummary,
                "Translating ${newHighlights.size} highlight${plural(newHighlights.size)}...",
                0.15f,
            )

            val enriched = enricher.enrich(newHighlights) { chunkIdx, totalChunks, start, end, total ->
                val chunkFraction = if (totalChunks <= 1) {
                    null // Indeterminate bar while waiting on a single LLM call
                } else {
                    0.15f + (chunkIdx.toFloat() / totalChunks.toFloat()) * 0.65f
                }
                val label = if (totalChunks <= 1) {
                    "Translating $total highlight${plural(total)}..."
                } else {
                    "Translating batch ${chunkIdx + 1}/$totalChunks (${start + 1}–$end of $total)..."
                }
                reportProgress(recordId, bookSummary, label, chunkFraction)
            }

            reportProgress(recordId, bookSummary, "Checking normalized duplicates...", 0.84f)

            // Second duplicate check after LLM normalization (e.g. "solía" -> "soler")
            // so two conjugations of the same base word do not create duplicate cards.
            val enrichedFieldArrays = enriched.map {
                CardFieldMapper.buildFieldArray(fieldNames, settings.fieldMappings, it)
            }
            val normalizedKeys = enrichedFieldArrays.map { it.firstOrNull().orEmpty() }
            val existingNormalized = ankiClient.findExistingKeys(
                modelId,
                normalizedKeys.filter { it.isNotBlank() }.distinct(),
            )

            val seenNormalized = mutableSetOf<String>()
            val finalFieldsList = mutableListOf<Array<String>>()
            val finalTagsList = mutableListOf<Set<String>>()

            enriched.forEachIndexed { idx, item ->
                val fields = enrichedFieldArrays[idx]
                val normKey = fields.firstOrNull().orEmpty()
                if (normKey.isNotBlank() && (normKey in existingNormalized || !seenNormalized.add(normKey))) {
                    duplicateCount++
                } else {
                    finalFieldsList.add(fields)
                    finalTagsList.add(CardFieldMapper.buildTags(item.highlight))
                }
            }

            if (finalFieldsList.isEmpty()) {
                val msg = "Already in AnkiDroid ($duplicateCount duplicate${plural(duplicateCount)} skipped)"
                historyStore.markSynced(recordId, addedCount = 0, duplicateCount = duplicateCount, message = msg)
                return@withContext SyncOutcome.Synced(0, duplicateCount, msg)
            }

            val deckLabel = settings.deckName.ifBlank { "AnkiDroid" }
            reportProgress(
                recordId,
                bookSummary,
                "Adding ${finalFieldsList.size} card${plural(finalFieldsList.size)} to $deckLabel...",
                0.92f,
            )

            val addedCount = ankiClient.addNotes(
                modelId = modelId,
                deckId = deckId,
                fieldsList = finalFieldsList,
                tagsList = finalTagsList,
            )

            if (addedCount <= 0) {
                val reason = "AnkiDroid rejected note insertion (check deck & Note Type)"
                historyStore.markUnsynced(recordId, reason)
                return@withContext SyncOutcome.Failed(reason)
            }

            if (settings.triggerAnkiWebSync) {
                reportProgress(recordId, bookSummary, "Triggering AnkiWeb sync...", 0.98f)
                ankiClient.triggerAnkiWebSync()
            }

            val msg = buildString {
                append("Added $addedCount card${plural(addedCount)} to $deckLabel")
                if (duplicateCount > 0) {
                    append(" ($duplicateCount duplicate${plural(duplicateCount)} skipped)")
                }
            }
            historyStore.markSynced(recordId, addedCount = addedCount, duplicateCount = duplicateCount, message = msg)
            SyncOutcome.Synced(addedCount, duplicateCount, msg)
        } catch (e: LlmEnrichmentException) {
            val reason = e.message ?: "Translation failed — tap Retry to try again"
            Log.w(TAG, "LLM enrichment failed for batch $recordId: $reason", e)
            historyStore.markUnsynced(recordId, reason)
            SyncOutcome.Failed(reason)
        } catch (e: SecurityException) {
            val reason = "AnkiDroid API permission denied — enable AnkiDroid API in AnkiDroid settings"
            Log.w(TAG, reason, e)
            historyStore.markUnsynced(recordId, reason)
            SyncOutcome.Failed(reason)
        } catch (e: Exception) {
            val reason = e.message ?: "Unexpected error syncing to AnkiDroid"
            Log.e(TAG, "Failed syncing batch $recordId", e)
            historyStore.markUnsynced(recordId, reason)
            SyncOutcome.Failed(reason)
        } finally {
            clearProgress(recordId)
        }
    }

    suspend fun syncAllUnsynced(): Int {
        val pending = historyStore.records.value.filter { it.status == SyncStatus.UNSYNCED }
        var syncedCount = 0
        for (record in pending) {
            if (syncRecord(record.id) is SyncOutcome.Synced) {
                syncedCount++
            }
        }
        return syncedCount
    }

    private fun plural(n: Int): String = if (n == 1) "" else "s"

    companion object {
        private const val TAG = "HighlightSyncProcessor"
    }
}
