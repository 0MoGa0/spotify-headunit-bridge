package de.dermogga.hubridge.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val Ok = Color(0xFF2E9E6A)
val Warn = Color(0xFFE0A030)

private val Dark = darkColorScheme(
    primary = Color(0xFF4DD0B1), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF005143), onPrimaryContainer = Color(0xFF6FF7D4),
    secondary = Color(0xFFB1CCC3), background = Color(0xFF0F1513), surface = Color(0xFF0F1513),
    surfaceContainer = Color(0xFF1B211F), surfaceContainerHigh = Color(0xFF252B29),
)
private val Light = lightColorScheme(
    primary = Color(0xFF006B59), onPrimary = Color.White,
    primaryContainer = Color(0xFF7CF8D6), onPrimaryContainer = Color(0xFF002019),
    secondary = Color(0xFF4B635B),
)

@Composable
fun HubTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, content = content)
}
