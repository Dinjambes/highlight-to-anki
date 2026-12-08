package com.koboanki.sync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koboanki.sync.anki.SyncProgress
import com.koboanki.sync.data.SyncStatus
import com.koboanki.sync.ui.screens.AnkiSetupScreen
import com.koboanki.sync.ui.screens.HistoryScreen
import com.koboanki.sync.ui.screens.ReceiveScreen
import com.koboanki.sync.ui.theme.CardSurface
import com.koboanki.sync.ui.theme.InkMuted
import com.koboanki.sync.ui.theme.InkPrimary
import com.koboanki.sync.ui.theme.PaperBackground

private enum class MainTab {
    RECEIVE,
    HISTORY,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(
    viewModel: MainViewModel,
    onRequestAnkiPermission: () -> Unit,
    onToggleReceiver: () -> Unit,
) {
    val receiverState by viewModel.receiverState.collectAsStateWithLifecycle()
    val historyRecords by viewModel.historyRecords.collectAsStateWithLifecycle()
    val activeSyncs by viewModel.activeSyncs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ankiState by viewModel.ankiState.collectAsStateWithLifecycle()
    val llmState by viewModel.llmState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.RECEIVE) }
    var showAnkiSetup by rememberSaveable { mutableStateOf(false) }

    // Handle Android back gesture / swipe-from-left on Anki Setup instead of closing the app.
    BackHandler(enabled = showAnkiSetup) {
        showAnkiSetup = false
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val unsyncedCount = historyRecords.count { it.status == SyncStatus.UNSYNCED }
    val needsAnkiSetup = !ankiState.isInstalled || !ankiState.hasPermission || !settings.isAnkiConfigured

    Scaffold(
        containerColor = PaperBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PaperBackground),
                title = {
                    Text(
                        text = when {
                            showAnkiSetup -> "Anki Setup"
                            currentTab == MainTab.RECEIVE -> "Kobo Anki Sync"
                            else -> ""
                        },
                    )
                },
                navigationIcon = {
                    if (showAnkiSetup) {
                        IconButton(onClick = { showAnkiSetup = false }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
                actions = {
                    if (!showAnkiSetup) {
                        IconButton(
                            onClick = {
                                viewModel.refreshAnkiMetadata()
                                showAnkiSetup = true
                            },
                        ) {
                            BadgedBox(
                                badge = {
                                    if (needsAnkiSetup) {
                                        Badge()
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = "Anki Setup",
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!showAnkiSetup) {
                NavigationBar(containerColor = CardSurface) {
                    NavigationBarItem(
                        selected = currentTab == MainTab.RECEIVE,
                        onClick = { currentTab = MainTab.RECEIVE },
                        icon = { Icon(Icons.Rounded.Podcasts, contentDescription = "Receive") },
                        label = { Text("Receive") },
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.HISTORY,
                        onClick = { currentTab = MainTab.HISTORY },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (unsyncedCount > 0) {
                                        Badge { Text(unsyncedCount.toString()) }
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.History, contentDescription = "History")
                            }
                        },
                        label = { Text("History") },
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val currentProgress = activeSyncs.values.firstOrNull()
            AnimatedVisibility(visible = currentProgress != null) {
                currentProgress?.let { progress ->
                    ActiveSyncBanner(
                        progress = progress,
                        extraCount = (activeSyncs.size - 1).coerceAtLeast(0),
                    )
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                when {
                    showAnkiSetup -> AnkiSetupScreen(
                        ankiState = ankiState,
                        llmState = llmState,
                        settings = settings,
                        onRequestPermission = onRequestAnkiPermission,
                        onRefresh = viewModel::refreshAnkiMetadata,
                        onSelectDeck = viewModel::selectDeck,
                        onCreateDeck = viewModel::createDeck,
                        onSelectModel = viewModel::selectModel,
                        onCreateDefaultModel = viewModel::createDefaultKoboModel,
                        onUpdateFieldMapping = viewModel::updateFieldMapping,
                        onSetHighlightLanguage = viewModel::setHighlightLanguage,
                        onSetTargetLanguage = viewModel::setTargetLanguage,
                        onSetTranslationMode = viewModel::setTranslationMode,
                        onSetWorkerUrl = viewModel::setWorkerUrl,
                        onCheckWorkerStatus = viewModel::checkWorkerStatus,
                        onSaveGeminiApiKey = viewModel::saveGeminiApiKey,
                        onClearGeminiApiKey = viewModel::clearGeminiApiKey,
                        onSetGeminiModel = viewModel::setGeminiModel,
                        onRefreshGeminiModels = viewModel::refreshGeminiModels,
                        onSetNormalizeToBaseForm = viewModel::setNormalizeToBaseForm,
                        onSetCustomSystemPrompt = viewModel::setCustomSystemPrompt,
                        onResetCustomSystemPrompt = viewModel::resetCustomSystemPrompt,
                        onSetAutoSync = viewModel::setAutoSync,
                        onSetTriggerAnkiWebSync = viewModel::setTriggerAnkiWebSync,
                        onSendMockHighlights = viewModel::sendMockHighlightBatch,
                    )

                    currentTab == MainTab.RECEIVE -> ReceiveScreen(
                        receiverState = receiverState,
                        ankiState = ankiState,
                        settings = settings,
                        onToggleReceiver = onToggleReceiver,
                        onOpenAnkiSetup = {
                            viewModel.refreshAnkiMetadata()
                            showAnkiSetup = true
                        },
                    )

                    currentTab == MainTab.HISTORY -> HistoryScreen(
                        records = historyRecords,
                        activeSyncs = activeSyncs,
                        onRetryRecord = viewModel::retryRecord,
                        onRetryAllUnsynced = viewModel::retryAllUnsynced,
                        onDeleteRecord = viewModel::deleteRecord,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveSyncBanner(
    progress: SyncProgress,
    extraCount: Int,
) {
    Surface(
        color = InkPrimary.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = InkPrimary,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val title = if (extraCount > 0) {
                        "Syncing ${progress.bookSummary} (+$extraCount more)"
                    } else {
                        "Syncing ${progress.bookSummary}"
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = progress.stage,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val fraction = progress.fraction
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = InkPrimary,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = InkPrimary,
                )
            }
        }
    }
}
