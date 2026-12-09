package com.koboanki.sync.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.koboanki.sync.BuildConfig
import com.koboanki.sync.anki.AnkiDeck
import com.koboanki.sync.anki.AnkiFieldSource
import com.koboanki.sync.anki.AnkiModel
import com.koboanki.sync.data.AnkiSyncSettings
import com.koboanki.sync.llm.GeminiModelCatalog
import com.koboanki.sync.llm.GeminiModelOption
import com.koboanki.sync.llm.LlmServiceStatus
import com.koboanki.sync.llm.LlmStatusParser
import com.koboanki.sync.llm.TranslationMode
import com.koboanki.sync.llm.TranslationPrompt
import com.koboanki.sync.ui.AnkiMetadataState
import com.koboanki.sync.ui.LlmUiState
import com.koboanki.sync.ui.theme.CardBorder
import com.koboanki.sync.ui.theme.CardSurface
import com.koboanki.sync.ui.theme.InkMuted
import com.koboanki.sync.ui.theme.SyncedGreen
import com.koboanki.sync.ui.theme.UnsyncedRed

private val WarningAmber = Color(0xFFB45309)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnkiSetupScreen(
    ankiState: AnkiMetadataState,
    llmState: LlmUiState,
    settings: AnkiSyncSettings,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onSelectDeck: (AnkiDeck) -> Unit,
    onCreateDeck: (String) -> Unit,
    onSelectModel: (AnkiModel) -> Unit,
    onCreateDefaultModel: () -> Unit,
    onUpdateFieldMapping: (String, AnkiFieldSource) -> Unit,
    onSetHighlightLanguage: (String) -> Unit,
    onSetTargetLanguage: (String) -> Unit,
    onSetTranslationMode: (TranslationMode) -> Unit,
    onCheckWorkerStatus: () -> Unit,
    onSaveGeminiApiKey: (String) -> Unit,
    onClearGeminiApiKey: () -> Unit,
    onSetGeminiModel: (String) -> Unit,
    onRefreshGeminiModels: () -> Unit,
    onSetNormalizeToBaseForm: (Boolean) -> Unit,
    onSetCustomSystemPrompt: (String) -> Unit,
    onResetCustomSystemPrompt: () -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
    onSetTriggerAnkiWebSync: (Boolean) -> Unit,
    onSendMockHighlights: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showNewDeckDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. AnkiDroid status & permission card
        SectionCard(title = "AnkiDroid Connection") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    val ok = ankiState.isInstalled && ankiState.hasPermission
                    Icon(
                        imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = if (ok) SyncedGreen else UnsyncedRed,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = when {
                                !ankiState.isInstalled -> "AnkiDroid not detected"
                                !ankiState.hasPermission -> "Permission required"
                                else -> "Connected to AnkiDroid"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = when {
                                !ankiState.isInstalled -> "Install AnkiDroid from Play Store or GitHub"
                                !ankiState.hasPermission -> "Allow reading & writing AnkiDroid database"
                                else -> "${ankiState.decks.size} deck(s), ${ankiState.models.size} note type(s)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = InkMuted,
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh AnkiDroid")
                }
            }

            if (ankiState.isInstalled && !ankiState.hasPermission) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onRequestPermission,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Grant AnkiDroid Permission")
                }
            }

            ankiState.errorMessage?.let { err ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = UnsyncedRed,
                )
            }
        }

        // 2. Languages (language-agnostic source & target for labels and Step 3 LLM)
        SectionCard(title = "Languages") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = settings.highlightLanguage,
                    onValueChange = onSetHighlightLanguage,
                    label = { Text("Highlight language") },
                    placeholder = { Text("e.g. Spanish") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = settings.targetLanguage,
                    onValueChange = onSetTargetLanguage,
                    label = { Text("Target language") },
                    placeholder = { Text("e.g. French") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Highlight language is the language you read in; target language is the language for translations and definitions (typically your native language).",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
            )
        }

        // 3. Translation Mode: Simple (built-in limited service) vs Advanced (Gemini API Key)
        TranslationProviderCard(
            settings = settings,
            llmState = llmState,
            onSetTranslationMode = onSetTranslationMode,
            onCheckWorkerStatus = onCheckWorkerStatus,
            onSaveGeminiApiKey = onSaveGeminiApiKey,
            onClearGeminiApiKey = onClearGeminiApiKey,
            onSetGeminiModel = onSetGeminiModel,
            onRefreshGeminiModels = onRefreshGeminiModels,
            onSetNormalizeToBaseForm = onSetNormalizeToBaseForm,
        )

        // 4. Deck picker
        SectionCard(title = "Target Deck") {
            val canQuery = ankiState.isInstalled && ankiState.hasPermission
            DeckDropdown(
                decks = ankiState.decks,
                selectedDeckName = settings.deckName,
                enabled = canQuery,
                onSelect = onSelectDeck,
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = { showNewDeckDialog = true },
                enabled = canQuery,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create New Deck")
            }
        }

        // 5. Note Type & Field Mapper
        SectionCard(title = "Note Type & Field Mapping") {
            val canQuery = ankiState.isInstalled && ankiState.hasPermission
            ModelDropdown(
                models = ankiState.models,
                selectedModelName = settings.modelName,
                enabled = canQuery,
                onSelect = onSelectModel,
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onCreateDefaultModel,
                enabled = canQuery,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Install Default \"Kobo Highlight\" Note Type")
            }

            if (ankiState.selectedModelFields.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = CardBorder)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Map Kobo & LLM fields to your Note Type:",
                    style = MaterialTheme.typography.labelLarge,
                    color = InkMuted,
                )
                Spacer(modifier = Modifier.height(8.dp))

                ankiState.selectedModelFields.forEachIndexed { index, fieldName ->
                    val currentSource = settings.fieldMappings[fieldName]
                        ?: AnkiFieldSource.guessForFieldName(fieldName, index)
                    FieldMappingRow(
                        fieldName = fieldName,
                        isSortField = index == 0,
                        highlightLanguage = settings.highlightLanguage,
                        targetLanguage = settings.targetLanguage,
                        selectedSource = currentSource,
                        onSelectSource = { onUpdateFieldMapping(fieldName, it) },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        // 6. Sync behavior & mock tester
        SectionCard(title = "Sync Behavior & Testing") {
            SwitchRow(
                title = "Auto-sync received highlights",
                subtitle = "Push to AnkiDroid as soon as Kobo finishes sending",
                checked = settings.autoSyncToAnki,
                onCheckedChange = onSetAutoSync,
            )
            Spacer(modifier = Modifier.height(10.dp))
            SwitchRow(
                title = "Trigger AnkiWeb sync (DO_SYNC)",
                subtitle = "Ask AnkiDroid to sync to AnkiWeb after adding cards",
                checked = settings.triggerAnkiWebSync,
                onCheckedChange = onSetTriggerAnkiWebSync,
            )

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = CardBorder)
            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = onSendMockHighlights,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Send Mock Highlight Batch")
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Simulates receiving 2 sample highlights from Kobo to test History & AnkiDroid.",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
            )
        }

        // 7. Advanced section (editable translation prompt in BYOK mode only + reset to default)
        AdvancedPromptSection(
            isByokMode = settings.translationMode == TranslationMode.ADVANCED_GEMINI_KEY,
            customSystemPrompt = settings.customSystemPrompt,
            onSavePrompt = onSetCustomSystemPrompt,
            onResetToDefault = onResetCustomSystemPrompt,
            onSwitchToByokMode = { onSetTranslationMode(TranslationMode.ADVANCED_GEMINI_KEY) },
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        ) {
            Text(
                text = "Kobo Anki Sync v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = InkMuted,
                textAlign = TextAlign.Center,
            )
            if (BuildConfig.DEBUG) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = UnsyncedRed.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, UnsyncedRed),
                ) {
                    Text(
                        text = "DEV VERSION",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = UnsyncedRed,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showNewDeckDialog) {
        NewDeckDialog(
            defaultPrefix = settings.highlightLanguage.trim().ifBlank { "Vocab" },
            onDismiss = { showNewDeckDialog = false },
            onCreate = { name ->
                showNewDeckDialog = false
                onCreateDeck(name)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranslationProviderCard(
    settings: AnkiSyncSettings,
    llmState: LlmUiState,
    onSetTranslationMode: (TranslationMode) -> Unit,
    onCheckWorkerStatus: () -> Unit,
    onSaveGeminiApiKey: (String) -> Unit,
    onClearGeminiApiKey: () -> Unit,
    onSetGeminiModel: (String) -> Unit,
    onRefreshGeminiModels: () -> Unit,
    onSetNormalizeToBaseForm: (Boolean) -> Unit,
) {
    val uriHandler = LocalUriHandler.current

    SectionCard(title = "Translation") {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = settings.translationMode == TranslationMode.SIMPLE_WORKER,
                onClick = { onSetTranslationMode(TranslationMode.SIMPLE_WORKER) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                label = { Text("Simple (No Key)") },
            )
            SegmentedButton(
                selected = settings.translationMode == TranslationMode.ADVANCED_GEMINI_KEY,
                onClick = { onSetTranslationMode(TranslationMode.ADVANCED_GEMINI_KEY) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                label = { Text("Advanced (Key)") },
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (settings.translationMode) {
            TranslationMode.SIMPLE_WORKER -> {
                Text(
                    text = "Uses a built-in hosted translation service — no API key needed. Usage is strictly limited per device and shared across all users (best for trying out the app); switch to Advanced (Key) mode with your own Gemini API key for higher limits.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                )
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = onCheckWorkerStatus,
                    enabled = llmState.workerStatus != LlmServiceStatus.Checking,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (llmState.workerStatus == LlmServiceStatus.Checking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Checking Service...")
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Check Service Status")
                    }
                }

                WorkerStatusBanner(
                    status = llmState.workerStatus,
                    onSwitchToAdvanced = { onSetTranslationMode(TranslationMode.ADVANCED_GEMINI_KEY) },
                )
            }

            TranslationMode.ADVANCED_GEMINI_KEY -> {
                var apiKeyDraft by remember { mutableStateOf("") }
                var showKeyText by remember { mutableStateOf(false) }

                Text(
                    text = "Calls the Google Gemini API directly with your own key (encrypted on-device via Android Keystore) so you can choose a stronger model and avoid shared limits.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                )

                Spacer(modifier = Modifier.height(10.dp))

                // One-click quick-link to Google AI Studio
                FilledTonalButton(
                    onClick = { uriHandler.openUri(GeminiModelCatalog.AI_STUDIO_API_KEY_URL) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Get a Gemini API key (AI Studio)")
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (llmState.hasSavedApiKey) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SyncedGreen.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, SyncedGreen.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = SyncedGreen,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Keystore encrypted (${llmState.maskedApiKeyHint ?: "saved"})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SyncedGreen,
                                )
                            }
                            IconButton(
                                onClick = onClearGeminiApiKey,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear API key",
                                    tint = InkMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    label = { Text(if (llmState.hasSavedApiKey) "Replace Gemini API Key" else "Gemini API Key") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    visualTransformation = if (showKeyText) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showKeyText = !showKeyText }) {
                            Icon(
                                imageVector = if (showKeyText) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showKeyText) "Hide key" else "Show key",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = {
                        onSaveGeminiApiKey(apiKeyDraft)
                        apiKeyDraft = ""
                    },
                    enabled = apiKeyDraft.trim().isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save Key Securely")
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = CardBorder)
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Gemini Model",
                        style = MaterialTheme.typography.labelLarge,
                        color = InkMuted,
                    )
                    TextButton(
                        onClick = onRefreshGeminiModels,
                        enabled = llmState.hasSavedApiKey && !llmState.isFetchingModels,
                    ) {
                        if (llmState.isFetchingModels) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Loading...")
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Verify & Load Models")
                        }
                    }
                }

                GeminiModelDropdown(
                    models = llmState.availableModels,
                    selectedModelId = settings.geminiModel,
                    onSelectModel = onSetGeminiModel,
                )

                llmState.modelsFeedback?.let { feedback ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (llmState.modelsFeedbackIsError) UnsyncedRed else SyncedGreen,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = CardBorder)
        Spacer(modifier = Modifier.height(12.dp))

        SwitchRow(
            title = "Normalize words to dictionary form",
            subtitle = "Convert conjugated/punctuated highlights (e.g. solía → soler, bajo. → el bajo)",
            checked = settings.normalizeToBaseForm,
            onCheckedChange = onSetNormalizeToBaseForm,
        )
    }
}

@Composable
private fun WorkerStatusBanner(
    status: LlmServiceStatus,
    onSwitchToAdvanced: () -> Unit,
) {
    if (status == LlmServiceStatus.Idle || status == LlmServiceStatus.Checking) return

    Spacer(modifier = Modifier.height(10.dp))

    when (status) {
        is LlmServiceStatus.Online -> {
            val quotaSummary = buildList {
                add("Model: ${status.model}")
                if (status.perMinuteLimit != null && status.perDayLimit != null) {
                    add("${status.perMinuteLimit}/min, ${status.perDayLimit}/day")
                }
                if (status.remainingDay != null) {
                    add("${status.remainingDay} left today")
                }
            }.joinToString(" • ")

            StatusBox(
                color = SyncedGreen,
                icon = Icons.Rounded.CheckCircle,
                title = "Service online",
                body = quotaSummary,
            )
        }

        is LlmServiceStatus.Overloaded -> {
            val retryNote = status.retryAfterSeconds?.let {
                " (retry in ~${LlmStatusParser.formatDuration(it)})"
            }.orEmpty()
            StatusBox(
                color = WarningAmber,
                icon = Icons.Rounded.WarningAmber,
                title = "Service overloaded$retryNote",
                body = status.message,
                actionLabel = "Use your own Gemini API key",
                onAction = onSwitchToAdvanced,
            )
        }

        is LlmServiceStatus.RateLimited -> {
            val retryNote = status.retryAfterSeconds?.let {
                " (retry in ${LlmStatusParser.formatDuration(it)})"
            }.orEmpty()
            StatusBox(
                color = WarningAmber,
                icon = Icons.Rounded.WarningAmber,
                title = "Rate limit reached$retryNote",
                body = status.message,
                actionLabel = "Switch to Advanced mode",
                onAction = onSwitchToAdvanced,
            )
        }

        is LlmServiceStatus.NotConfigured -> {
            StatusBox(
                color = UnsyncedRed,
                icon = Icons.Rounded.ErrorOutline,
                title = "Service unavailable",
                body = status.message,
                actionLabel = "Use your own Gemini API key",
                onAction = onSwitchToAdvanced,
            )
        }

        is LlmServiceStatus.InvalidApiKey -> {
            StatusBox(
                color = UnsyncedRed,
                icon = Icons.Rounded.ErrorOutline,
                title = "Authentication failed",
                body = status.message,
            )
        }

        is LlmServiceStatus.NotImplemented -> {
            StatusBox(
                color = WarningAmber,
                icon = Icons.Rounded.WarningAmber,
                title = "Not implemented yet",
                body = status.message,
            )
        }

        is LlmServiceStatus.Error -> {
            StatusBox(
                color = UnsyncedRed,
                icon = Icons.Rounded.ErrorOutline,
                title = "Connection error",
                body = status.message,
            )
        }

        else -> Unit
    }
}

@Composable
private fun StatusBox(
    color: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = color,
                )
            }
            if (body.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GeminiModelDropdown(
    models: List<GeminiModelOption>,
    selectedModelId: String,
    onSelectModel: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var useCustom by remember(selectedModelId, models) {
        mutableStateOf(selectedModelId.isNotBlank() && models.none { it.id == selectedModelId })
    }
    var customModelDraft by remember(selectedModelId) { mutableStateOf(selectedModelId) }

    val selectedLabel = models.firstOrNull { it.id == selectedModelId }
        ?.let { "${it.displayName} (${it.id})" }
        ?: if (selectedModelId.isNotBlank()) "Custom: $selectedModelId" else "Select a Gemini model..."

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            models.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(option.displayName, fontWeight = FontWeight.Medium)
                            val sub = if (option.description.isNotBlank()) {
                                "${option.id} — ${option.description}"
                            } else {
                                option.id
                            }
                            Text(sub, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                        }
                    },
                    onClick = {
                        expanded = false
                        useCustom = false
                        onSelectModel(option.id)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Custom model ID...") },
                onClick = {
                    expanded = false
                    useCustom = true
                },
            )
        }
    }

    if (useCustom) {
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = customModelDraft,
            onValueChange = {
                customModelDraft = it
                onSelectModel(it)
            },
            label = { Text("Custom Gemini model ID") },
            placeholder = { Text("e.g. gemini-2.5-flash") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AdvancedPromptSection(
    isByokMode: Boolean,
    customSystemPrompt: String,
    onSavePrompt: (String) -> Unit,
    onResetToDefault: () -> Unit,
    onSwitchToByokMode: () -> Unit,
) {
    val defaultPrompt = TranslationPrompt.DEFAULT_PROMPT_TEMPLATE
    val isModified = customSystemPrompt.isNotBlank() && customSystemPrompt.trim() != defaultPrompt.trim()
    var expanded by remember { mutableStateOf(false) }
    var draft by remember {
        mutableStateOf(if (customSystemPrompt.isEmpty()) defaultPrompt else customSystemPrompt)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, CardBorder),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isByokMode && isModified) "Advanced (Custom Prompt)" else "Advanced",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when {
                            !isByokMode -> "Custom prompt editing requires Advanced (API Key) mode"
                            expanded -> "Customize the system prompt sent to Gemini"
                            else -> "Tap to inspect or edit the translation prompt"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = InkMuted,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    HorizontalDivider(color = CardBorder)
                    Spacer(modifier = Modifier.height(12.dp))

                    if (!isByokMode) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = WarningAmber.copy(alpha = 0.09f),
                            border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = WarningAmber,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Locked in Simple (No Key) mode",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = WarningAmber,
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "The built-in translation service uses a fixed flashcard prompt to prevent abuse. Switch to Advanced mode with your own Gemini API key to edit the prompt.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = onSwitchToByokMode) {
                                    Text("Switch to Advanced (Key) mode")
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    OutlinedTextField(
                        value = if (isByokMode) draft else defaultPrompt,
                        onValueChange = { updated ->
                            if (isByokMode) {
                                val clipped = updated.take(TranslationPrompt.MAX_CUSTOM_PROMPT_LENGTH)
                                draft = clipped
                                onSavePrompt(clipped)
                            }
                        },
                        enabled = isByokMode,
                        readOnly = !isByokMode,
                        label = { Text(if (isByokMode) "Translation prompt" else "Default prompt (read-only)") },
                        minLines = 7,
                        maxLines = 14,
                        textStyle = MaterialTheme.typography.bodySmall,
                        supportingText = {
                            if (isByokMode) {
                                Text(
                                    "${draft.length}/${TranslationPrompt.MAX_CUSTOM_PROMPT_LENGTH} • " +
                                        "Placeholders: {{highlight_language}}, {{target_language}}, {{normalization_rule}}",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (isByokMode) {
                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "Leaving this blank falls back to the default prompt. The JSON output schema (word, translation, definition, example_sentence, example_translation) stays enforced automatically so cards still import cleanly into AnkiDroid.",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = {
                                draft = defaultPrompt
                                onResetToDefault()
                            },
                            enabled = isModified || draft.trim() != defaultPrompt.trim(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reset Prompt to Default")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, CardBorder),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeckDropdown(
    decks: List<AnkiDeck>,
    selectedDeckName: String,
    enabled: Boolean,
    onSelect: (AnkiDeck) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selectedDeckName.ifBlank { "Select a deck..." },
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Deck") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
        ) {
            decks.forEach { deck ->
                DropdownMenuItem(
                    text = { Text(deck.name) },
                    onClick = {
                        expanded = false
                        onSelect(deck)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelDropdown(
    models: List<AnkiModel>,
    selectedModelName: String,
    enabled: Boolean,
    onSelect: (AnkiModel) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selectedModelName.ifBlank { "Select a Note Type..." },
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Note Type") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
        ) {
            models.forEach { model ->
                DropdownMenuItem(
                    text = { Text(model.name) },
                    onClick = {
                        expanded = false
                        onSelect(model)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FieldMappingRow(
    fieldName: String,
    isSortField: Boolean,
    highlightLanguage: String,
    targetLanguage: String,
    selectedSource: AnkiFieldSource,
    onSelectSource: (AnkiFieldSource) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (isSortField) "$fieldName (duplicate check key)" else fieldName,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(4.dp))
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = !expanded },
        ) {
            OutlinedTextField(
                value = selectedSource.displayLabel(highlightLanguage, targetLanguage),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                AnkiFieldSource.entries.forEach { source ->
                    DropdownMenuItem(
                        text = { Text(source.displayLabel(highlightLanguage, targetLanguage)) },
                        onClick = {
                            expanded = false
                            onSelectSource(source)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun NewDeckDialog(
    defaultPrefix: String,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var deckName by remember(defaultPrefix) { mutableStateOf("$defaultPrefix::Kobo") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Anki Deck") },
        text = {
            OutlinedTextField(
                value = deckName,
                onValueChange = { deckName = it },
                label = { Text("Deck name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(deckName) },
                enabled = deckName.trim().isNotEmpty(),
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
