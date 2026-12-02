package com.cogsack.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Shell only (AGENT_RULES: no later-phase features early). Task-thread step
 * cards, permission dialogs and the Files/Terminal/Preview tabs arrive in
 * Phase 5.
 */
@Composable
fun AgentScreen(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize().padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = "Agent", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Agent loop with step cards and sandbox tools — coming in Phase 5.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}
