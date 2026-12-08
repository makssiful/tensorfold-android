package com.thinkoff.tensorfold.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object TFTheme {
    val Bg = Color(0xFF08080C)
    val Surface = Color(0xFF15151E)
    val SurfaceRaised = Color(0xFF1E1E2B)
    val Border = Color.White.copy(alpha = 0.09f)
    val Magenta = Color(0xFFFF00FF)
    val HotPink = Color(0xFFFF69B4)
    val Lavender = Color(0xFFE6B8FF)
    val DeepMagenta = Color(0xFFC71585)
    val TextSoft = Color(0xFFD2D0DC)
    val TextMuted = Color(0xFF9894A8)
    val TextDim = Color(0xFF656178)

    val AccentGradient = Brush.horizontalGradient(
        listOf(Color(0xFFFF77C8), Magenta, Color(0xFFD896FF)),
    )

    val UserBubbleGradient = Brush.linearGradient(
        listOf(DeepMagenta, Color(0xFF7C28B9)),
    )
}

private val TensorFoldColorScheme = darkColorScheme(
    primary = TFTheme.HotPink,
    secondary = TFTheme.Lavender,
    background = TFTheme.Bg,
    surface = TFTheme.Surface,
    surfaceVariant = TFTheme.SurfaceRaised,
    onPrimary = Color.White,
    onBackground = TFTheme.TextSoft,
    onSurface = TFTheme.TextSoft,
    onSurfaceVariant = TFTheme.TextMuted,
)

@Composable
fun TensorFoldTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TensorFoldColorScheme,
        content = content,
    )
}
