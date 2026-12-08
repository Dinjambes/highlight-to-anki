package com.koboanki.sync

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.koboanki.sync.anki.AnkiDroidClient
import com.koboanki.sync.ui.AppRoot
import com.koboanki.sync.ui.MainViewModel
import com.koboanki.sync.ui.theme.KoboAnkiTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val ankiPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                viewModel.refreshAnkiMetadata()
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                // Start listening even if notifications are denied; Foreground Service still runs.
                viewModel.toggleReceiver()
            }

            KoboAnkiTheme {
                AppRoot(
                    viewModel = viewModel,
                    onRequestAnkiPermission = {
                        ankiPermissionLauncher.launch(AnkiDroidClient.ANKI_READ_WRITE_PERMISSION)
                    },
                    onToggleReceiver = {
                        val isListening = viewModel.receiverState.value.isListening
                        if (!isListening && needsNotificationPermission()) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.toggleReceiver()
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAnkiMetadata()
    }

    private fun needsNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
    }
}
