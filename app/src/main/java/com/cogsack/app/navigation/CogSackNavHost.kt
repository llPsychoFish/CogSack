package com.cogsack.app.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cogsack.app.ui.agent.AgentScreen
import com.cogsack.app.ui.chat.ChatScreen
import com.cogsack.app.ui.models.ModelsScreen
import com.cogsack.app.ui.settings.SettingsScreen

/** The four UI_SPEC destinations — single source of truth for routes and tabs. */
object CogSackNavHost {
    const val CHAT = "chat"
    const val AGENT = "agent"
    const val MODELS = "models"
    const val SETTINGS = "settings"

    /**
     * Chat opened for a specific model (tap a row on the Models screen).
     *
     * A separate destination instead of an optional argument on [CHAT] so the tab
     * keeps a stable route and the new chat starts with its own [SavedStateHandle]
     * (a different `modelPath` must not be swallowed by a restored conversation).
     */
    const val CHAT_WITH_MODEL = "chat/model/{modelPath}"

    fun chatWithModel(modelPath: String): String =
        "chat/model/" + android.net.Uri.encode(modelPath)
}

private data class BottomTab(
    val route: String,
    val label: String,
    val contentDescription: String,
    val icon: ImageVector
)

private val bottomTabs = listOf(
    BottomTab(CogSackNavHost.CHAT, "Chat", "Chat screen", Icons.Filled.Chat),
    BottomTab(CogSackNavHost.AGENT, "Agent", "Agent screen", Icons.Filled.SmartToy),
    BottomTab(CogSackNavHost.MODELS, "Models", "Models screen", Icons.Filled.Dns),
    BottomTab(CogSackNavHost.SETTINGS, "Settings", "Settings screen", Icons.Filled.Settings)
)

@Composable
fun CogSackNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        modifier = modifier,
        bottomBar = {
            // NavigationBarItem default height is 80dp — satisfies the 48dp
            // touch-target rule from UI_SPEC Accessibility.
            NavigationBar {
                bottomTabs.forEach { tab ->
                    val selected = currentDestination?.hierarchy?.any { destination ->
                        destination.route == tab.route ||
                            destination.route?.startsWith("${tab.route}/") == true
                    } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.contentDescription
                            )
                        },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = CogSackNavHost.CHAT,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(CogSackNavHost.CHAT) { ChatScreen(onChooseModel = { openModels(navController) }) }
            composable(
                route = CogSackNavHost.CHAT_WITH_MODEL,
                arguments = listOf(navArgument("modelPath") { type = NavType.StringType })
            ) {
                ChatScreen(onChooseModel = { openModels(navController) })
            }
            composable(CogSackNavHost.AGENT) { AgentScreen() }
            composable(CogSackNavHost.MODELS) {
                ModelsScreen(
                    onOpenModel = { path ->
                        navController.navigate(CogSackNavHost.chatWithModel(path)) {
                            // A model tap always starts a fresh conversation on it.
                            popUpTo(CogSackNavHost.CHAT) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable(CogSackNavHost.SETTINGS) { SettingsScreen() }
        }
    }
}

private fun openModels(navController: androidx.navigation.NavHostController) {
    navController.navigate(CogSackNavHost.MODELS) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
