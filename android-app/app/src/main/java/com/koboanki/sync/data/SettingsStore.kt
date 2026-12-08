package com.koboanki.sync.data

import android.content.Context
import com.koboanki.sync.anki.AnkiFieldSource
import com.koboanki.sync.llm.GeminiModelCatalog
import com.koboanki.sync.llm.TranslationMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class AnkiSyncSettings(
    val highlightLanguage: String = AnkiFieldSource.DEFAULT_HIGHLIGHT_LANGUAGE,
    val targetLanguage: String = AnkiFieldSource.DEFAULT_TARGET_LANGUAGE,
    val translationMode: TranslationMode = TranslationMode.SIMPLE_WORKER,
    val workerUrl: String = GeminiModelCatalog.DEFAULT_WORKER_URL,
    val geminiModel: String = GeminiModelCatalog.DEFAULT_MODEL_ID,
    val normalizeToBaseForm: Boolean = true,
    /** Empty string means use [com.koboanki.sync.llm.TranslationPrompt.DEFAULT_PROMPT_TEMPLATE]. */
    val customSystemPrompt: String = "",
    val deckId: Long? = null,
    val deckName: String = "",
    val modelId: Long? = null,
    val modelName: String = "",
    val fieldMappings: Map<String, AnkiFieldSource> = emptyMap(),
    val autoSyncToAnki: Boolean = true,
    val triggerAnkiWebSync: Boolean = true,
    val httpPort: Int = ProtocolConstants.DEFAULT_HTTP_PORT,
    val discoveryPort: Int = ProtocolConstants.DEFAULT_DISCOVERY_PORT,
) {
    val isAnkiConfigured: Boolean
        get() = deckId != null && modelId != null
}

/**
 * Stores non-sensitive user preferences (languages, translation mode, Worker
 * URL, Gemini model choice, and AnkiDroid deck/Note Type mappings).
 *
 * The Gemini API key is stored separately inside [com.koboanki.sync.llm.SecureKeyStore]
 * encrypted with Android Keystore.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AnkiSyncSettings> = _settings.asStateFlow()

    fun update(transform: (AnkiSyncSettings) -> AnkiSyncSettings) {
        val next = transform(_settings.value)
        prefs.edit().putString(KEY_SETTINGS_JSON, json.encodeToString(next)).apply()
        _settings.value = next
    }

    private fun load(): AnkiSyncSettings {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return AnkiSyncSettings()
        // Migrate legacy Step 2 enum value cleanly on APK upgrade.
        val migrated = raw.replace("\"TRANSLATION_FR\"", "\"TRANSLATION\"")
        return runCatching { json.decodeFromString<AnkiSyncSettings>(migrated) }
            .getOrDefault(AnkiSyncSettings())
    }

    companion object {
        private const val PREFS_NAME = "kobo_anki_settings"
        private const val KEY_SETTINGS_JSON = "settings_json"
    }
}
