package com.cogsack.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.VisualTransformation
import android.annotation.SuppressLint
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cogsack.app.core.security.ApiKeyStore
import com.cogsack.app.tools.web.SearchProviderFactory
import com.cogsack.app.tools.web.SearchOutcome
import com.cogsack.app.ui.theme.CogSackTheme

/**
 * Settings screen for managing search API keys and preferences.
 * Key field is masked; keys never logged; encrypted store excluded from backup.
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Search API Keys section
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Search API Keys", style = MaterialTheme.typography.titleMedium)
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(8.dp))

                // Tavily key form
                ApiKeyForm(
                    providerId = SettingsViewModel.PROVIDER_TAVILY,
                    providerName = "Tavily",
                    currentKey = state.tavilyKey,
                    onSave = { key -> viewModel.saveKey(SettingsViewModel.PROVIDER_TAVILY, key) },
                    onTest = { viewModel.testKey(SettingsViewModel.PROVIDER_TAVILY) },
                    onRemove = { viewModel.removeKey(SettingsViewModel.PROVIDER_TAVILY) },
                    isTesting = state.testingProvider == SettingsViewModel.PROVIDER_TAVILY,
                    testResult = state.tavilyTestResult
                )

                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(16.dp))

                // Placeholder for future providers
                Text(
                    "Additional providers (Exa, Brave, Serper) — coming soon",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Fallback status section
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Fallback", style = MaterialTheme.typography.titleMedium)
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(16.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "DuckDuckGo fallback: available (best-effort, no API key required)",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // About / version
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("About", style = MaterialTheme.typography.titleMedium)
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "CogSack v1.0",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Local LLM chat with web search and agent mode.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** Form for a single provider's API key: masked input, save/test/remove. */
@Composable
fun ApiKeyForm(
    providerId: String,
    providerName: String,
    currentKey: String?,
    onSave: (String) -> Unit,
    onTest: () -> Unit,
    onRemove: () -> Unit,
    isTesting: Boolean,
    testResult: String?,
    modifier: Modifier = Modifier
) {
    var keyText by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var showRemoveConfirm by remember { mutableStateOf(false) }

    // Display text - masked when not showing key
    val displayText = if (showKey) keyText else "•".repeat(keyText.length)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Provider header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("$providerName API Key", style = MaterialTheme.typography.titleSmall)
            if (currentKey != null) {
                Text("✓ Key saved", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        // Key input field (masked by default)
        OutlinedTextField(
            value = displayText,
            onValueChange = { newDisplayText ->
                // When not showing key, we can't easily map masked input back to real text
                // So only allow editing when key is visible
                if (showKey) {
                    keyText = newDisplayText
                }
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(if (currentKey != null) "•••••••• (tap to replace)" else "Enter API key") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            ),
            visualTransformation = VisualTransformation.None,
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        imageVector = if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (showKey) "Hide key" else "Show key",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            singleLine = true
        )

        // Action buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (keyText.isNotBlank()) onSave(keyText)
                },
                enabled = keyText.isNotBlank(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Save", maxLines = 1, softWrap = false)
            }

            Button(
                onClick = onTest,
                enabled = currentKey != null && !isTesting,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Test", maxLines = 1, softWrap = false)
                    }
                }
            }

            Button(
                onClick = { showRemoveConfirm = true },
                enabled = currentKey != null,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                shape = MaterialTheme.shapes.medium
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Remove", maxLines = 1, softWrap = false)
                }
            }
        }

        // Test result
        testResult?.let { result ->
            Text(
                text = result,
                style = MaterialTheme.typography.bodySmall,
                color = if (result.startsWith("✓")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }

        // Remove confirmation dialog
        if (showRemoveConfirm) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showRemoveConfirm = false },
                title = { Text("Remove $providerName key?") },
                text = { Text("This cannot be undone. You'll need to re-enter the key to use $providerName again.") },
                confirmButton = {
                    TextButton(onClick = { onRemove(); showRemoveConfirm = false }) {
                        Text("Remove", style = MaterialTheme.typography.labelLarge.copy(color = MaterialTheme.colorScheme.error))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showRemoveConfirm = false }) { Text("Cancel") }
                }
            )
        }
    }
}
@SuppressLint("ViewModelConstructorInComposable")
@Preview(showBackground = true)
@Composable
fun SettingsScreenPreview() {
    CogSackTheme {
        SettingsScreen(
            viewModel = SettingsViewModel(
                apiKeyStore = FakeApiKeyStore(),
                searchFactory = com.cogsack.app.tools.web.SearchProviderFactory(
                    tavily = FakeTavilyProvider(),
                    duckDuckGo = FakeDuckDuckGoProvider(),
                    apiKeyStore = FakeApiKeyStore()
                )
            )
        )
    }
}

// Preview fakes
class FakeApiKeyStore : ApiKeyStore {
    private var keys = mutableMapOf<String, String>()
    override suspend fun getKey(provider: String): String? = keys[provider]
    override suspend fun putKey(provider: String, key: String) { keys[provider] = key }
    override suspend fun removeKey(provider: String) { keys.remove(provider) }
    override suspend fun hasKey(provider: String): Boolean = keys.containsKey(provider)
}

class FakeTavilyProvider : com.cogsack.app.tools.web.SearchProvider {
    override val name = "tavily"
    override suspend fun search(query: String, maxResults: Int): com.cogsack.app.tools.web.SearchReply = com.cogsack.app.tools.web.SearchReply.Hits(emptyList())
}

class FakeDuckDuckGoProvider : com.cogsack.app.tools.web.SearchProvider {
    override val name = "duckduckgo"
    override suspend fun search(query: String, maxResults: Int): com.cogsack.app.tools.web.SearchReply = com.cogsack.app.tools.web.SearchReply.Hits(emptyList())
}