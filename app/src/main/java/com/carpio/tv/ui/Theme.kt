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
            primary = Accent, secondary = Color(0xFFFF7043),
            background = Color(0xFF0E0F13), surface = Color(0xFF16181E),
            surfaceVariant = Color(0xFF22252D)
        ),
        content = content
    )
}
