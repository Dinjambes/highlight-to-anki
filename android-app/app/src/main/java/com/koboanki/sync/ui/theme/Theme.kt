package com.koboanki.sync.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PaperBackground = Color(0xFFF7F6F2)
val CardSurface = Color(0xFFFFFFFF)
val CardBorder = Color(0xFFE4E4E7)
val InkPrimary = Color(0xFF1E3A5F)
val InkDark = Color(0xFF18181B)
val InkMuted = Color(0xFF6B7280)
val ListeningAccent = Color(0xFF0F766E)
val SyncedGreen = Color(0xFF16A34A)
val WarningAmber = Color(0xFFD97706)
val UnsyncedRed = Color(0xFFDC2626)

private val LightColors = lightColorScheme(
    primary = InkPrimary,
    onPrimary = Color.White,
    secondary = ListeningAccent,
    onSecondary = Color.White,
    background = PaperBackground,
    onBackground = InkDark,
    surface = CardSurface,
    onSurface = InkDark,
    surfaceVariant = Color(0xFFEDEBE4),
    onSurfaceVariant = InkMuted,
    outline = CardBorder,
    error = UnsyncedRed,
    onError = Color.White,
)

@Composable
fun KoboAnkiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content,
    )
}
