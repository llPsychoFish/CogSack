package com.cogsack.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalConfiguration

private val DarkColorScheme = darkColorScheme()
private val LightColorScheme = lightColorScheme()

/**
 * Dark-first Material 3 theme for CogSack (UI_SPEC: dark-first with light option,
 * dynamic color off). Derives dark/light from isSystemInDarkTheme() when
 * darkTheme is not explicitly set; defaults to dark per UI_SPEC.
 * dynamicColor is kept as a parameter but not applied per UI_SPEC.
 */
@Composable
fun CogSackTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val configuration = LocalConfiguration.current
    val systemDarkTheme =
        (configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    val useDark = if (darkTheme) systemDarkTheme else false
    val colorScheme = when {
        useDark -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
