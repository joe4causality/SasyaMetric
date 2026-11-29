package com.plantsplat.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Scheme = darkColorScheme(
    primary = Color(0xFF7AC74F),
    onPrimary = Color(0xFF0B2010),
    secondary = Color(0xFFB5651D),
    background = Color(0xFF0F1411),
    surface = Color(0xFF151B17),
    surfaceVariant = Color(0xFF1E2621),
)

@Composable
fun PlantSplatTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
