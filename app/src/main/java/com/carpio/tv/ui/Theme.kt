package com.carpio.tv.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFFE53935)

@Composable
fun CarpioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, onPrimary = Color.White,
            primaryContainer = Accent, onPrimaryContainer = Color.White,
            secondary = Color(0xFFE6E6E6), onSecondary = Color(0xFF111111),
            tertiary = Color.White,
            background = Color(0xFF0E0F13), surface = Color(0xFF1C1F27),
            surfaceVariant = Color(0xFF22252D),
            surfaceContainerHigh = Color(0xFF1C1F27), surfaceContainerHighest = Color(0xFF262A33),
            surfaceContainer = Color(0xFF1C1F27), outline = Color(0xFF787C86)
        ),
        content = content
    )
}
