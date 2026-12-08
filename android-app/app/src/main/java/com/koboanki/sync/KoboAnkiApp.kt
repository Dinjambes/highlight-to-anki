package com.koboanki.sync

import android.app.Application
import com.koboanki.sync.anki.AnkiDroidClient
import com.koboanki.sync.anki.HighlightSyncProcessor
import com.koboanki.sync.data.ReceptionHistoryStore
import com.koboanki.sync.data.SettingsStore
import com.koboanki.sync.llm.GeminiTranslationEnricher
import com.koboanki.sync.llm.SecureKeyStore
import com.koboanki.sync.llm.TranslationGatewayClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Application entry point holding lightweight singleton dependencies shared
 * between MainActivity and ReceiverForegroundService.
 */
class KoboAnkiApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var settingsStore: SettingsStore
        private set

    lateinit var secureKeyStore: SecureKeyStore
        private set

    lateinit var gatewayClient: TranslationGatewayClient
        private set

    lateinit var historyStore: ReceptionHistoryStore
        private set

    lateinit var ankiClient: AnkiDroidClient
        private set

    lateinit var syncProcessor: HighlightSyncProcessor
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        secureKeyStore = SecureKeyStore(this)
        gatewayClient = TranslationGatewayClient()
        historyStore = ReceptionHistoryStore(File(filesDir, "reception_history.json"))
        ankiClient = AnkiDroidClient(this)
        val enricher = GeminiTranslationEnricher(
            settingsStore = settingsStore,
            secureKeyStore = secureKeyStore,
        )
        syncProcessor = HighlightSyncProcessor(
            ankiClient = ankiClient,
            settingsStore = settingsStore,
            historyStore = historyStore,
            enricher = enricher,
        )
    }
}
