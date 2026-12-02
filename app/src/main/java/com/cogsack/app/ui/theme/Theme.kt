package com.cogsack.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme()
private val LightColorScheme = lightColorScheme()

/**
 * Dark-first Material 3 theme for CogSack (UI_SPEC: dark-first with light option,
 * dynamic color off). Defaults to the dark scheme; callers can opt into light.
 */
@Composable
fun CogSackTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        // Dynamic color is intentionally off per UI_SPEC; kept as a parameter for
        // a future opt-in once brand colors are defined.
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
