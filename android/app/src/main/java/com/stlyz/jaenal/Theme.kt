package com.stlyz.jaenal

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val JaenalColors = darkColorScheme(
    primary = Color(0xFF86E8DE),
    onPrimary = Color(0xFF101014),
    background = Color(0xFF101014),
    onBackground = Color(0xFFD4D4D4),
    surface = Color(0xFF16161C),
    onSurface = Color(0xFFD4D4D4),
    surfaceVariant = Color(0xFF23232B),
    onSurfaceVariant = Color(0xFFC8C8D0),
)

@Composable
fun JaenalTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = JaenalColors, content = content)
}
