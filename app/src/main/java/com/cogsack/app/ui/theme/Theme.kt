package com.cogsack.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme()
private val LightColorScheme = lightColorScheme()

/**
 * Dark-first Material 3 theme for CogSack (UI_SPEC: dark-first with light
 * option, dynamic color off). `darkTheme = true` (the default) renders the dark
 * scheme; pass false for the light option. The previous implementation gated the
 * dark scheme on the *system* setting, so the default rendered light on a
 * light-mode device.
 */
@Composable
fun CogSackTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
