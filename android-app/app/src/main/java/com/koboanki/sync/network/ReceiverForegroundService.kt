package com.koboanki.sync.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.koboanki.sync.KoboAnkiApp
import com.koboanki.sync.MainActivity
import com.koboanki.sync.R
import com.koboanki.sync.data.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ReceiverServiceState(
    val isListening: Boolean = false,
    val localAddresses: List<String> = emptyList(),
    val httpPort: Int = ProtocolConstants.DEFAULT_HTTP_PORT,
    val discoveryPort: Int = ProtocolConstants.DEFAULT_DISCOVERY_PORT,
    val lastEvent: String? = null,
    val errorMessage: String? = null,
)

/**
 * User-triggered Foreground Service that keeps the UDP discovery responder and
 * embedded Ktor HTTP server alive while waiting for highlights from a Kobo.
 */
class ReceiverForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var udpResponder: UdpDiscoveryResponder? = null
    private var httpServer: KtorHighlightServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopListening()
                stopSelf()
            }

            else -> startListening()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopListening()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startListening() {
        if (_state.value.isListening) return

        val app = application as KoboAnkiApp
        val settings = app.settingsStore.settings.value
        val httpPort = settings.httpPort
        val discoveryPort = settings.discoveryPort

        ensureNotificationChannel()
        val addresses = LocalNetworkUtils.localLanAddresses()
        val displayEndpoint = addresses.firstOrNull()?.let { "http://$it:$httpPort" } ?: "port $httpPort"

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Listening for Kobo on $displayEndpoint"),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )

        try {
            acquireMulticastLock()

            val ktor = KtorHighlightServer(httpPort = httpPort) { payload, sourceIp ->
                // 1. Durably save the received batch BEFORE Ktor returns 200 OK.
                val record = app.historyStore.addBatch(payload, sourceIp)
                val count = payload.highlights.size
                _state.value = _state.value.copy(
                    lastEvent = "Received $count highlight(s) from $sourceIp",
                    errorMessage = null,
                )

                // 2. Process into AnkiDroid asynchronously so Kobo doesn't time out.
                if (app.settingsStore.settings.value.autoSyncToAnki) {
                    app.appScope.launch {
                        app.syncProcessor.syncRecord(record.id)
                    }
                }
            }
            ktor.start()
            httpServer = ktor

            val udp = UdpDiscoveryResponder(
                discoveryPort = discoveryPort,
                httpPort = httpPort,
                onDiscover = { remoteIp, replyUrl ->
                    _state.value = _state.value.copy(
                        lastEvent = "Kobo discovered ($remoteIp -> $replyUrl)",
                    )
                },
            )
            udp.start(serviceScope)
            udpResponder = udp

            _state.value = ReceiverServiceState(
                isListening = true,
                localAddresses = addresses,
                httpPort = httpPort,
                discoveryPort = discoveryPort,
                lastEvent = null,
                errorMessage = null,
            )
            Log.i(TAG, "Receiver started (HTTP :$httpPort, UDP :$discoveryPort)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start receiver", e)
            stopListening()
            _state.value = ReceiverServiceState(
                isListening = false,
                errorMessage = e.message ?: "Failed to start local server",
            )
            stopSelf()
        }
    }

    private fun stopListening() {
        udpResponder?.stop()
        udpResponder = null

        httpServer?.stop()
        httpServer = null

        releaseMulticastLock()

        _state.value = _state.value.copy(isListening = false)
    }

    private fun acquireMulticastLock() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        multicastLock = wifiManager.createMulticastLock("kobo_anki_udp_discovery").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ReceiverForegroundService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Kobo Anki Sync")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "ReceiverFgService"
        private const val CHANNEL_ID = "kobo_anki_receiver"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_START = "com.koboanki.sync.action.START"
        private const val ACTION_STOP = "com.koboanki.sync.action.STOP"

        private val _state = MutableStateFlow(ReceiverServiceState())
        val state: StateFlow<ReceiverServiceState> = _state.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, ReceiverForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ReceiverForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
