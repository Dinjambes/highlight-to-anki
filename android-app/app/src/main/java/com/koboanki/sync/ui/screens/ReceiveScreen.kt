package com.koboanki.sync.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koboanki.sync.data.AnkiSyncSettings
import com.koboanki.sync.network.ReceiverServiceState
import com.koboanki.sync.ui.AnkiMetadataState
import com.koboanki.sync.ui.theme.CardBorder
import com.koboanki.sync.ui.theme.CardSurface
import com.koboanki.sync.ui.theme.InkMuted
import com.koboanki.sync.ui.theme.InkPrimary
import com.koboanki.sync.ui.theme.ListeningAccent
import com.koboanki.sync.ui.theme.UnsyncedRed

@Composable
fun ReceiveScreen(
    receiverState: ReceiverServiceState,
    ankiState: AnkiMetadataState,
    settings: AnkiSyncSettings,
    onToggleReceiver: () -> Unit,
    onOpenAnkiSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isListening = receiverState.isListening
    val buttonColor by animateColorAsState(
        targetValue = if (isListening) ListeningAccent else InkPrimary,
        label = "receiveButtonColor",
    )

    val pulseTransition = rememberInfiniteTransition(label = "receivePulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseScale",
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseAlpha",
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Subtle status header when active or on error
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                receiverState.errorMessage != null -> {
                    Text(
                        text = receiverState.errorMessage,
                        color = UnsyncedRed,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }

                isListening -> {
                    val primaryIp = receiverState.localAddresses.firstOrNull()
                    val endpoint = if (primaryIp != null) {
                        "http://$primaryIp:${receiverState.httpPort}  •  UDP ${receiverState.discoveryPort}"
                    } else {
                        "HTTP :${receiverState.httpPort}  •  UDP ${receiverState.discoveryPort}"
                    }
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = ListeningAccent.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, ListeningAccent.copy(alpha = 0.25f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = ListeningAccent,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = endpoint,
                                style = MaterialTheme.typography.labelLarge,
                                color = ListeningAccent,
                            )
                        }
                    }
                }
            }
        }

        // Centered large circular "Receive" button (matches mockup)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(270.dp),
            ) {
                if (isListening) {
                    Box(
                        modifier = Modifier
                            .size(220.dp)
                            .scale(pulseScale)
                            .clip(CircleShape)
                            .background(ListeningAccent.copy(alpha = pulseAlpha)),
                    )
                }

                Surface(
                    modifier = Modifier
                        .size(220.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleReceiver),
                    shape = CircleShape,
                    color = buttonColor,
                    shadowElevation = if (isListening) 10.dp else 6.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (isListening) "Listening" else "Receive",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.3.sp,
                        )
                        if (isListening) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Tap to stop",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = when {
                    isListening && receiverState.lastEvent != null -> receiverState.lastEvent
                    isListening -> "Ready — tap Sync on your Kobo e-reader"
                    else -> "Tap Receive, then trigger Sync on your Kobo"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = InkMuted,
                textAlign = TextAlign.Center,
            )
        }

        // Bottom status strip showing target Anki deck or prompting one-tap setup
        val setupReady = ankiState.isInstalled && ankiState.hasPermission && settings.isAnkiConfigured
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenAnkiSetup),
            shape = RoundedCornerShape(16.dp),
            color = CardSurface,
            border = BorderStroke(1.dp, CardBorder),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (setupReady) "Target AnkiDroid Deck" else "AnkiDroid Setup Required",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (setupReady) InkMuted else UnsyncedRed,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = when {
                            setupReady -> "${settings.deckName}  •  ${settings.modelName}"
                            !ankiState.isInstalled -> "Install AnkiDroid to auto-insert cards"
                            !ankiState.hasPermission -> "Grant AnkiDroid database permission"
                            else -> "Choose a Deck and Note Type"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Anki Setup",
                    tint = InkPrimary,
                )
            }
        }
    }
}
