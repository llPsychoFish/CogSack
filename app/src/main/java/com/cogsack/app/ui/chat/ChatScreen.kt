package com.cogsack.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cogsack.app.core.model.SearchHit
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import com.cogsack.app.ui.theme.CogSackTheme

internal const val COMPOSER_TAG = "chat_composer"

internal fun formatGb(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) "%.1f GB".format(gb) else "%d MB".format(bytes / (1024 * 1024))
}

private fun previewState(
    vararg messages: MessageUiModel,
    isGenerating: Boolean = false,
    stats: com.cogsack.app.inference.GenerationStats? = null,
    error: String? = null,
    oom: OomError? = null
): ChatUiState {
    val streamingId = messages.lastOrNull()?.takeIf { isGenerating }?.id
    return ChatUiState(
        conversationId = 1L,
        messages = messages.toList(),
        streamingMessageId = streamingId,
        streamingText = if (isGenerating) messages.last().content else "",
        stats = stats,
        error = error,
        oom = oom
    )
}

private fun previewMessage(id: Long, role: MessageRole, content: String) =
    MessageUiModel(id, 1L, role, content, null, id * 1000L)

@Preview(showBackground = true)
@Composable
private fun ChatEmptyPreview() {
    CogSackTheme {
        ChatContent(
            state = previewState(),
            onSend = {},
            onStop = {},
            onDismissError = {},
            onDismissOom = {},
            onChooseModel = {},
            onToggleSearch = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatStreamingPreview() {
    CogSackTheme {
        ChatContent(
            state = previewState(
                previewMessage(1L, MessageRole.USER, "Explain the sandbox in two lines."),
                previewMessage(
                    2L,
                    MessageRole.ASSISTANT,
                    "The agent runs commands inside an Alpine rootfs via PRoot, so it behaves like Linux " +
                        "without root.\n\n```sh\nproot -r ./alpine /bin/sh\n```"
                ),
                isGenerating = true,
                stats = com.cogsack.app.inference.GenerationStats(tokensPerSec = 18.4, nTokens = 96)
            ),
            onSend = {},
            onStop = {},
            onDismissError = {},
            onDismissOom = {},
            onChooseModel = {},
            onToggleSearch = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatOomPreview() {
    CogSackTheme {
        ChatContent(
            state = previewState(
                previewMessage(1L, MessageRole.USER, "Hello"),
                oom = OomError("qwen2.5-4b-instruct", 5_368_709_120, 1_073_741_824)
            ),
            onSend = {},
            onStop = {},
            onDismissError = {},
            onDismissOom = {},
            onChooseModel = {},
            onToggleSearch = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ChatSearchEnabledPreview() {
    CogSackTheme {
        ChatContent(
            state = previewState(
                previewMessage(1L, MessageRole.USER, "What's new in Kotlin 2.1?"),
                previewMessage(2L, MessageRole.ASSISTANT, "Kotlin 2.1 adds ...")
            ).copy(searchEnabled = true, searchState = SearchState.Searching("Kotlin 2.1 features")),
            onSend = {},
            onStop = {},
            onDismissError = {},
            onDismissOom = {},
            onChooseModel = {},
            onToggleSearch = {}
        )
    }
}

/**
 * Offline chat against the loaded GGUF model. State and streaming live in
 * [ChatViewModel]; this file only draws it.
 */
@Composable
fun ChatScreen(
    modifier: Modifier = Modifier,
    onChooseModel: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ChatContent(
        state = state,
        onSend = viewModel::send,
        onStop = viewModel::stop,
        onDismissError = viewModel::dismissError,
        onDismissOom = viewModel::dismissOom,
        onChooseModel = onChooseModel,
        onToggleSearch = {},
        modifier = modifier
    )
}

@Composable
fun AskScreen(
    modifier: Modifier = Modifier,
    onChooseModel: () -> Unit = {},
    viewModel: AskViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ChatContent(
        state = state,
        onSend = viewModel::send,
        onStop = viewModel::stop,
        onDismissError = viewModel::dismissError,
        onDismissOom = viewModel::dismissOom,
        onChooseModel = onChooseModel,
        onToggleSearch = { viewModel.setSearchEnabled(!state.searchEnabled) },
        modifier = modifier
    )
}

@Composable
internal fun ChatContent(
    state: ChatUiState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onDismissError: () -> Unit,
    onDismissOom: () -> Unit,
    onChooseModel: () -> Unit,
    onToggleSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Follow the stream. scrollToItem (not animate) keeps up with token-rate growth
    // without queueing animations the user has to wait through.
    LaunchedEffect(state.messages.size, state.streamingText.length) {
        if (state.messages.isNotEmpty()) listState.scrollToItem(state.messages.lastIndex)
    }

    Column(modifier = modifier.fillMaxSize().imePadding()) {
        // Search toggle + state indicator row (only for Ask mode)
        if (state.searchEnabled || state.searchState != SearchState.Idle) {
            SearchToggleRow(
                searchEnabled = state.searchEnabled,
                searchState = state.searchState,
                lastSearchQuery = state.lastSearchQuery,
                onToggle = onToggleSearch,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        // Model chip (shown when model is loaded)
        if (state.modelLoaded) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Model loaded",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            if (state.messages.isEmpty()) {
                if (state.modelLoaded) {
                    EmptyState(modifier = Modifier.align(Alignment.Center))
                } else {
                    LoadModelEmptyState(onChooseModel = onChooseModel, modifier = Modifier.align(Alignment.Center))
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        MessageBubble(
                            message = message,
                            isStreaming = message.id == state.streamingMessageId,
                            citations = state.citations,
                            onCitationClick = { number ->
                                // TODO: Open source sheet for this citation
                            }
                        )
                    }
                }
            }
        }

        state.stats?.let { stats ->
            Text(
                text = "%.1f tok/s · %d tokens".format(stats.tokensPerSec, stats.nTokens),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        state.error?.let { message ->
            ErrorBanner(message = message, onDismiss = onDismissError)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).testTag(COMPOSER_TAG),
                placeholder = { Text("Message") },
                maxLines = 5,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                shape = MaterialTheme.shapes.extraLarge
            )
            val canSend = draft.isNotBlank() && !state.isGenerating && state.modelLoaded
            IconButton(
                onClick = {
                    if (state.isGenerating) {
                        onStop()
                    } else if (canSend) {
                        onSend(draft)
                        draft = ""
                    }
                },
                enabled = state.isGenerating || canSend,
                modifier = Modifier
                    .size(56.dp)
                    .semantics { contentDescription = if (state.isGenerating) "Stop generating" else "Send message" }
            ) {
                if (state.isGenerating) {
                    Icon(Icons.Filled.Stop, contentDescription = null)
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                }
            }
        }
    }

    state.oom?.let { oom ->
        AlertDialog(
            onDismissRequest = onDismissOom,
            icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
            title = { Text("Model too large for this device") },
            text = {
                Text(
                    "${oom.modelName} needs about ${formatGb(oom.estimatedRamBytes)} of RAM " +
                        "and only ${formatGb(oom.availableRamBytes)} is available. " +
                        "Pick a smaller model to keep chatting — your messages are safe."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissOom()
                        onChooseModel()
                    }
                ) { Text("Choose smaller model") }
            },
            dismissButton = {
                TextButton(onClick = onDismissOom) { Text("Close") }
            }
        )
    }
}

@Composable
private fun SearchToggleRow(
    searchEnabled: Boolean,
    searchState: SearchState,
    lastSearchQuery: String?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Search toggle button
        Button(
            onClick = onToggle,
            modifier = Modifier.weight(1f, fill = false),
            colors = if (searchEnabled)
                androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer
                )
            else
                androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = colors.surfaceVariant,
                    contentColor = colors.onSurfaceVariant
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = if (searchEnabled) colors.onPrimaryContainer else colors.onSurfaceVariant
                )
                Text(
                    text = if (searchEnabled) "Search ON" else "Search OFF",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        // Search state indicator
        when (searchState) {
            is SearchState.Searching -> {
                SearchStateChip(
                    text = "Searching…",
                    icon = Icons.Filled.Info,
                    color = colors.primary,
                    lastSearchQuery = lastSearchQuery
                )
            }
            is SearchState.Fetching -> {
                SearchStateChip(
                    text = "Fetching…",
                    icon = Icons.Filled.CloudOff,
                    color = colors.secondary,
                    lastSearchQuery = lastSearchQuery
                )
            }
            is SearchState.UsingFallback -> {
                val provider = (searchState as SearchState.UsingFallback).provider
                SearchStateChip(
                    text = "Using fallback: $provider",
                    icon = Icons.Filled.Warning,
                    color = colors.tertiary,
                    lastSearchQuery = lastSearchQuery
                )
            }
            is SearchState.Offline -> {
                val reason = (searchState as SearchState.Offline).reason
                SearchStateChip(
                    text = "Offline: $reason",
                    icon = Icons.Filled.CloudOff,
                    color = colors.error,
                    lastSearchQuery = lastSearchQuery
                )
            }
            SearchState.Idle -> {
                // No indicator when idle
            }
        }
    }
}

@Composable
private fun SearchStateChip(
    text: String,
    icon: ImageVector,
    color: Color,
    lastSearchQuery: String?,
    modifier: Modifier = Modifier
) {
    Surface(
        color = color.copy(alpha = 0.1f),
        shape = MaterialTheme.shapes.small,
        modifier = modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall.copy(color = color),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                lastSearchQuery?.let { query ->
                    Text(
                        text = "Query: $query",
                        style = MaterialTheme.typography.labelSmall.copy(color = color.copy(alpha = 0.7f)),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Start a conversation", style = MaterialTheme.typography.titleMedium)
        Text(
            "Everything runs on this device — nothing is sent anywhere.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun LoadModelEmptyState(
    onChooseModel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        androidx.compose.material3.Icon(
            imageVector = Icons.Filled.Memory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp)
        )
        Text("No model loaded", style = MaterialTheme.typography.titleMedium)
        Text(
            "Import a GGUF model on the Models tab, then tap below to load it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Button(onClick = onChooseModel) {
            Text("Choose model")
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        content = {
            Row(
                modifier = Modifier.padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    )
}
