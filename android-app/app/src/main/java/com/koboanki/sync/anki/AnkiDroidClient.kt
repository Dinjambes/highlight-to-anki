package com.koboanki.sync.anki

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.ichi2.anki.api.AddContentApi

data class AnkiDeck(
    val id: Long,
    val name: String,
)

data class AnkiModel(
    val id: Long,
    val name: String,
)

/**
 * Clean Kotlin wrapper around AnkiDroid's [AddContentApi] content provider.
 */
class AnkiDroidClient(private val context: Context) {

    fun getAnkiDroidPackageName(): String? {
        return runCatching { AddContentApi.getAnkiDroidPackageName(context) }.getOrNull()
    }

    fun isAnkiDroidInstalled(): Boolean = getAnkiDroidPackageName() != null

    fun hasDatabasePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            ANKI_READ_WRITE_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun getDecks(): List<AnkiDeck> {
        val api = AddContentApi(context)
        val raw = api.deckList ?: return emptyList()
        return raw.entries
            .map { (id, name) -> AnkiDeck(id = id, name = name) }
            .sortedBy { it.name.lowercase() }
    }

    fun createDeck(name: String): Long? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val api = AddContentApi(context)
        return api.addNewDeck(trimmed)
    }

    fun getModels(): List<AnkiModel> {
        val api = AddContentApi(context)
        val raw = api.modelList ?: return emptyList()
        return raw.entries
            .map { (id, name) -> AnkiModel(id = id, name = name) }
            .sortedBy { it.name.lowercase() }
    }

    fun getFieldNames(modelId: Long): List<String> {
        val api = AddContentApi(context)
        return api.getFieldList(modelId)?.toList().orEmpty()
    }

    /**
     * Installs a ready-to-use "Kobo Highlight" Note Type via addNewCustomModel().
     * If a Note Type with the same name already exists, returns its existing ID.
     */
    fun createDefaultKoboModel(deckId: Long?): Long? {
        val existing = getModels().firstOrNull { it.name.equals(DEFAULT_MODEL_NAME, ignoreCase = true) }
        if (existing != null) return existing.id

        val api = AddContentApi(context)
        val fields = arrayOf(
            "Word",
            "Context",
            "Translation",
            "Definition",
            "Example",
            "ExampleTranslation",
            "Annotation",
            "Book",
            "CreatedAt",
        )
        val cardNames = arrayOf("Recognition")
        val qfmt = arrayOf(
            """
            <div class="word">{{Word}}</div>
            {{#Book}}<div class="book">{{Book}}</div>{{/Book}}
            """.trimIndent(),
        )
        val afmt = arrayOf(
            """
            {{FrontSide}}
            <hr id="answer">
            {{#Translation}}<div class="translation">{{Translation}}</div>{{/Translation}}
            {{#Definition}}<div class="definition">{{Definition}}</div>{{/Definition}}
            {{#Context}}<div class="context">"...{{Context}}..."</div>{{/Context}}
            {{#Example}}<div class="example">"{{Example}}"</div>{{/Example}}
            {{#ExampleTranslation}}<div class="example-translation">{{ExampleTranslation}}</div>{{/ExampleTranslation}}
            {{#Annotation}}<div class="annotation">Note: {{Annotation}}</div>{{/Annotation}}
            """.trimIndent(),
        )
        val css = """
            .card {
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                font-size: 20px;
                text-align: center;
                color: #1f2937;
                background-color: #ffffff;
                padding: 16px;
            }
            .word { font-size: 28px; font-weight: 700; margin-bottom: 8px; }
            .book { font-size: 13px; color: #6b7280; }
            .translation { font-size: 24px; font-weight: 600; color: #1d4ed8; margin-top: 12px; }
            .definition { font-size: 16px; color: #374151; margin-top: 10px; }
            .context { font-size: 14px; color: #475569; margin-top: 10px; background: #f1f5f9; padding: 8px 12px; border-radius: 8px; }
            .example { font-size: 15px; font-style: italic; color: #4b5563; margin-top: 10px; }
            .example-translation { font-size: 14px; color: #6b7280; margin-top: 4px; }
            .annotation { font-size: 14px; color: #0f766e; margin-top: 12px; }
        """.trimIndent()

        return api.addNewCustomModel(
            DEFAULT_MODEL_NAME,
            fields,
            cardNames,
            qfmt,
            afmt,
            css,
            deckId,
            0,
        )
    }

    /**
     * Checks which first-field keys already exist in AnkiDroid for [modelId]
     * using bulk findDuplicateNotes().
     */
    fun findExistingKeys(modelId: Long, keys: List<String>): Set<String> {
        if (keys.isEmpty()) return emptySet()
        val api = AddContentApi(context)
        val duplicates = api.findDuplicateNotes(modelId, keys) ?: return emptySet()

        val existing = mutableSetOf<String>()
        for (i in 0 until duplicates.size()) {
            val keyIndex = duplicates.keyAt(i)
            val notes = duplicates.valueAt(i)
            if (!notes.isNullOrEmpty() && keyIndex in keys.indices) {
                existing.add(keys[keyIndex])
            }
        }
        return existing
    }

    /**
     * Bulk-inserts notes into AnkiDroid via AddContentApi.addNotes().
     */
    fun addNotes(
        modelId: Long,
        deckId: Long,
        fieldsList: List<Array<String>>,
        tagsList: List<Set<String>>,
    ): Int {
        if (fieldsList.isEmpty()) return 0
        val api = AddContentApi(context)
        return api.addNotes(modelId, deckId, fieldsList, tagsList)
    }

    /**
     * Fires AnkiDroid's DO_SYNC intent so newly inserted notes sync to AnkiWeb.
     */
    fun triggerAnkiWebSync(): Boolean {
        val pkg = getAnkiDroidPackageName() ?: return false
        return runCatching {
            val intent = Intent(ACTION_DO_SYNC).apply {
                setPackage(pkg)
            }
            context.sendBroadcast(intent)
            true
        }.onFailure { e ->
            Log.w(TAG, "Failed to send DO_SYNC intent to AnkiDroid", e)
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "AnkiDroidClient"
        const val ANKI_READ_WRITE_PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
        const val ACTION_DO_SYNC = "com.ichi2.anki.DO_SYNC"
        const val DEFAULT_MODEL_NAME = "Kobo Highlight"
    }
}
