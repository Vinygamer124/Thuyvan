package com.creatortools.thuyvan.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Gold = Color(0xFFD4A24C)
private val BrandDark = darkColorScheme(
    primary = Gold, onPrimary = Color(0xFF3B2A00), primaryContainer = Color(0xFF574100), onPrimaryContainer = Color(0xFFFFDEA1),
    secondary = Color(0xFFD8C4A0), background = Color(0xFF0B0A09), surface = Color(0xFF131110),
    surfaceContainer = Color(0xFF1B1917), surfaceContainerHigh = Color(0xFF24211E), onSurface = Color(0xFFEAE1D9), onBackground = Color(0xFFEAE1D9)
)
private val BrandLight = lightColorScheme(primary = Color(0xFF7A5900), primaryContainer = Color(0xFFFFDEA1), secondary = Color(0xFF6B5C3F))

@Composable
fun ThuyVanTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> BrandDark
        else -> BrandLight
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
