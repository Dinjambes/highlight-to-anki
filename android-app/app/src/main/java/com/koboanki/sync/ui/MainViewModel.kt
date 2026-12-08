package com.koboanki.sync.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.koboanki.sync.KoboAnkiApp
import com.koboanki.sync.anki.AnkiDeck
import com.koboanki.sync.anki.AnkiFieldSource
import com.koboanki.sync.anki.AnkiModel
import com.koboanki.sync.anki.SyncOutcome
import com.koboanki.sync.anki.SyncProgress
import com.koboanki.sync.data.AnkiSyncSettings
import com.koboanki.sync.data.HighlightItem
import com.koboanki.sync.data.HighlightsPayload
import com.koboanki.sync.data.ProtocolConstants
import com.koboanki.sync.data.ReceptionRecord
import com.koboanki.sync.llm.GeminiModelCatalog
import com.koboanki.sync.llm.GeminiModelOption
import com.koboanki.sync.llm.GeminiModelsFetchResult
import com.koboanki.sync.llm.LlmServiceStatus
import com.koboanki.sync.llm.TranslationMode
import com.koboanki.sync.llm.TranslationPrompt
import com.koboanki.sync.network.ReceiverForegroundService
import com.koboanki.sync.network.ReceiverServiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

data class AnkiMetadataState(
    val isInstalled: Boolean = false,
    val hasPermission: Boolean = false,
    val decks: List<AnkiDeck> = emptyList(),
    val models: List<AnkiModel> = emptyList(),
    val selectedModelFields: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

data class LlmUiState(
    val workerStatus: LlmServiceStatus = LlmServiceStatus.Idle,
    val hasSavedApiKey: Boolean = false,
    val maskedApiKeyHint: String? = null,
    val availableModels: List<GeminiModelOption> = GeminiModelCatalog.defaultPresets,
    val isFetchingModels: Boolean = false,
    val modelsFeedback: String? = null,
    val modelsFeedbackIsError: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as KoboAnkiApp

    val receiverState: StateFlow<ReceiverServiceState> = ReceiverForegroundService.state
    val historyRecords: StateFlow<List<ReceptionRecord>> = app.historyStore.records
    val activeSyncs: StateFlow<Map<String, SyncProgress>> = app.syncProcessor.activeProgress
    val settings: StateFlow<AnkiSyncSettings> = app.settingsStore.settings

    private val _ankiState = MutableStateFlow(AnkiMetadataState())
    val ankiState: StateFlow<AnkiMetadataState> = _ankiState.asStateFlow()

    private val _llmState = MutableStateFlow(
        LlmUiState(
            hasSavedApiKey = app.secureKeyStore.hasGeminiApiKey(),
            maskedApiKeyHint = app.secureKeyStore.getMaskedApiKeyHint(),
        ),
    )
    val llmState: StateFlow<LlmUiState> = _llmState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        refreshAnkiMetadata()
    }

    fun toggleReceiver() {
        if (receiverState.value.isListening) {
            ReceiverForegroundService.stop(app)
        } else {
            ReceiverForegroundService.start(app)
        }
    }

    fun refreshAnkiMetadata() {
        viewModelScope.launch {
            _ankiState.value = _ankiState.value.copy(isLoading = true, errorMessage = null)
            val result = withContext(Dispatchers.IO) {
                val installed = app.ankiClient.isAnkiDroidInstalled()
                val granted = installed && app.ankiClient.hasDatabasePermission()
                if (!installed || !granted) {
                    return@withContext AnkiMetadataState(
                        isInstalled = installed,
                        hasPermission = granted,
                        isLoading = false,
                    )
                }

                try {
                    val decks = app.ankiClient.getDecks()
                    val models = app.ankiClient.getModels()
                    val currentSettings = app.settingsStore.settings.value
                    val activeModelId = currentSettings.modelId
                        ?.takeIf { id -> models.any { it.id == id } }
                    val fields = activeModelId?.let { app.ankiClient.getFieldNames(it) }.orEmpty()

                    AnkiMetadataState(
                        isInstalled = true,
                        hasPermission = true,
                        decks = decks,
                        models = models,
                        selectedModelFields = fields,
                        isLoading = false,
                    )
                } catch (e: Exception) {
                    AnkiMetadataState(
                        isInstalled = installed,
                        hasPermission = granted,
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to query AnkiDroid API",
                    )
                }
            }
            _ankiState.value = result
        }
    }

    fun selectDeck(deck: AnkiDeck) {
        app.settingsStore.update { it.copy(deckId = deck.id, deckName = deck.name) }
    }

    fun createDeck(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val newId = withContext(Dispatchers.IO) {
                runCatching { app.ankiClient.createDeck(trimmed) }.getOrNull()
            }
            if (newId != null) {
                app.settingsStore.update { it.copy(deckId = newId, deckName = trimmed) }
                _snackbarMessage.value = "Created deck \"$trimmed\""
                refreshAnkiMetadata()
            } else {
                _snackbarMessage.value = "Could not create deck in AnkiDroid"
            }
        }
    }

    fun selectModel(model: AnkiModel) {
        viewModelScope.launch {
            val fields = withContext(Dispatchers.IO) {
                runCatching { app.ankiClient.getFieldNames(model.id) }.getOrDefault(emptyList())
            }
            val defaultMappings = buildMap {
                fields.forEachIndexed { index, fieldName ->
                    val existing = app.settingsStore.settings.value.fieldMappings[fieldName]
                    put(fieldName, existing ?: AnkiFieldSource.guessForFieldName(fieldName, index))
                }
            }
            app.settingsStore.update {
                it.copy(
                    modelId = model.id,
                    modelName = model.name,
                    fieldMappings = defaultMappings,
                )
            }
            _ankiState.value = _ankiState.value.copy(selectedModelFields = fields)
        }
    }

    fun createDefaultKoboModel() {
        viewModelScope.launch {
            val deckId = settings.value.deckId
            val modelId = withContext(Dispatchers.IO) {
                runCatching { app.ankiClient.createDefaultKoboModel(deckId) }.getOrNull()
            }
            if (modelId != null) {
                val fields = withContext(Dispatchers.IO) {
                    runCatching { app.ankiClient.getFieldNames(modelId) }.getOrDefault(emptyList())
                }
                val mappings = fields.mapIndexed { idx, name ->
                    name to AnkiFieldSource.guessForFieldName(name, idx)
                }.toMap()
                app.settingsStore.update {
                    it.copy(
                        modelId = modelId,
                        modelName = "Kobo Highlight",
                        fieldMappings = mappings,
                    )
                }
                _snackbarMessage.value = "Ready: \"Kobo Highlight\" Note Type"
                refreshAnkiMetadata()
            } else {
                _snackbarMessage.value = "Could not create Note Type in AnkiDroid"
            }
        }
    }

    fun updateFieldMapping(fieldName: String, source: AnkiFieldSource) {
        app.settingsStore.update { current ->
            current.copy(fieldMappings = current.fieldMappings + (fieldName to source))
        }
    }

    fun setHighlightLanguage(language: String) {
        app.settingsStore.update { it.copy(highlightLanguage = language) }
    }

    fun setTargetLanguage(language: String) {
        app.settingsStore.update { it.copy(targetLanguage = language) }
    }

    // --- Translation (LLM) configuration ---

    fun setTranslationMode(mode: TranslationMode) {
        app.settingsStore.update { it.copy(translationMode = mode) }
    }

    fun setWorkerUrl(url: String) {
        app.settingsStore.update { it.copy(workerUrl = url) }
        if (_llmState.value.workerStatus != LlmServiceStatus.Idle) {
            _llmState.value = _llmState.value.copy(workerStatus = LlmServiceStatus.Idle)
        }
    }

    fun checkWorkerStatus() {
        viewModelScope.launch {
            _llmState.value = _llmState.value.copy(workerStatus = LlmServiceStatus.Checking)
            val url = settings.value.workerUrl
            val deviceId = withContext(Dispatchers.IO) { app.secureKeyStore.getOrCreateDeviceId() }
            val status = app.gatewayClient.checkWorkerStatus(url, deviceId)
            _llmState.value = _llmState.value.copy(workerStatus = status)
        }
    }

    fun saveGeminiApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            _snackbarMessage.value = "Enter a Gemini API key first"
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { app.secureKeyStore.saveGeminiApiKey(trimmed) }.isSuccess
            }
            if (saved) {
                _llmState.value = _llmState.value.copy(
                    hasSavedApiKey = true,
                    maskedApiKeyHint = app.secureKeyStore.getMaskedApiKeyHint(),
                    modelsFeedback = "API key encrypted with Android Keystore",
                    modelsFeedbackIsError = false,
                )
                _snackbarMessage.value = "Gemini API key saved securely"
            } else {
                _snackbarMessage.value = "Failed to encrypt API key in Android Keystore"
            }
        }
    }

    fun clearGeminiApiKey() {
        app.secureKeyStore.clearGeminiApiKey()
        _llmState.value = _llmState.value.copy(
            hasSavedApiKey = false,
            maskedApiKeyHint = null,
            availableModels = GeminiModelCatalog.defaultPresets,
            modelsFeedback = "API key removed",
            modelsFeedbackIsError = false,
        )
        _snackbarMessage.value = "Gemini API key cleared"
    }

    fun setGeminiModel(modelId: String) {
        app.settingsStore.update { it.copy(geminiModel = modelId.trim()) }
    }

    fun setNormalizeToBaseForm(enabled: Boolean) {
        app.settingsStore.update { it.copy(normalizeToBaseForm = enabled) }
    }

    fun setCustomSystemPrompt(prompt: String) {
        val clipped = prompt.take(TranslationPrompt.MAX_CUSTOM_PROMPT_LENGTH)
        val stored = if (clipped.trim() == TranslationPrompt.DEFAULT_PROMPT_TEMPLATE.trim()) "" else clipped
        app.settingsStore.update { it.copy(customSystemPrompt = stored) }
    }

    fun resetCustomSystemPrompt() {
        app.settingsStore.update { it.copy(customSystemPrompt = "") }
        _snackbarMessage.value = "Translation prompt reset to default"
    }

    fun refreshGeminiModels() {
        viewModelScope.launch {
            val key = withContext(Dispatchers.IO) { app.secureKeyStore.getGeminiApiKey() }
            if (key.isNullOrBlank()) {
                _llmState.value = _llmState.value.copy(
                    modelsFeedback = "Save a Gemini API key first to load live models.",
                    modelsFeedbackIsError = true,
                )
                return@launch
            }

            _llmState.value = _llmState.value.copy(
                isFetchingModels = true,
                modelsFeedback = null,
                modelsFeedbackIsError = false,
            )

            when (val result = app.gatewayClient.fetchAvailableGeminiModels(key)) {
                is GeminiModelsFetchResult.Success -> {
                    _llmState.value = _llmState.value.copy(
                        isFetchingModels = false,
                        availableModels = result.models,
                        modelsFeedback = "Key verified • Loaded ${result.models.size} Gemini model(s)",
                        modelsFeedbackIsError = false,
                    )
                }

                is GeminiModelsFetchResult.Failure -> {
                    _llmState.value = _llmState.value.copy(
                        isFetchingModels = false,
                        modelsFeedback = result.message,
                        modelsFeedbackIsError = true,
                    )
                }
            }
        }
    }

    // --- Sync behavior & history actions ---

    fun setAutoSync(enabled: Boolean) {
        app.settingsStore.update { it.copy(autoSyncToAnki = enabled) }
    }

    fun setTriggerAnkiWebSync(enabled: Boolean) {
        app.settingsStore.update { it.copy(triggerAnkiWebSync = enabled) }
    }

    fun retryRecord(recordId: String) {
        viewModelScope.launch {
            val outcome = app.syncProcessor.syncRecord(recordId)
            _snackbarMessage.value = when (outcome) {
                is SyncOutcome.Synced -> outcome.message
                is SyncOutcome.Failed -> outcome.reason
            }
        }
    }

    fun retryAllUnsynced() {
        viewModelScope.launch {
            val synced = app.syncProcessor.syncAllUnsynced()
            _snackbarMessage.value = if (synced > 0) {
                "Synced $synced batch(es) to AnkiDroid"
            } else {
                "No unsynced batches could be synced — check Anki Setup"
            }
        }
    }

    fun deleteRecord(recordId: String) {
        app.historyStore.deleteRecord(recordId)
    }

    /**
     * Injects a mocked Kobo highlight batch through the real history + AnkiDroid
     * pipeline so Step 2 can be tested standalone before connecting a Kobo.
     */
    fun sendMockHighlightBatch() {
        viewModelScope.launch {
            val now = Instant.now().toString()
            val mockPayload = HighlightsPayload(
                device = ProtocolConstants.DEVICE_KOBO,
                highlights = listOf(
                    HighlightItem(
                        text = "madrugar",
                        annotation = "to wake up early",
                        context = "El joven pastor tuvo que madrugar para llevar sus ovejas antes",
                        bookTitle = "El Alquimista",
                        createdAt = now,
                    ),
                    HighlightItem(
                        text = "aprovechar el tiempo",
                        annotation = "",
                        context = "Le enseñó que siempre debía aprovechar el tiempo durante cada jornada",
                        bookTitle = "El Alquimista",
                        createdAt = now,
                    ),
                ),
            )
            val record = withContext(Dispatchers.IO) {
                app.historyStore.addBatch(mockPayload, sourceIp = "mock-test")
            }
            if (settings.value.autoSyncToAnki) {
                val outcome = app.syncProcessor.syncRecord(record.id)
                _snackbarMessage.value = when (outcome) {
                    is SyncOutcome.Synced -> "Mock test: ${outcome.message}"
                    is SyncOutcome.Failed -> "Mock saved (unsynced): ${outcome.reason}"
                }
            } else {
                _snackbarMessage.value = "Mock batch added to History (Auto-sync off)"
            }
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }
}
