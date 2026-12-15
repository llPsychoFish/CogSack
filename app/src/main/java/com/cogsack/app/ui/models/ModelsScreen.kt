package com.cogsack.app.ui.models

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cogsack.app.data.model.ModelStatus
import com.cogsack.app.inference.RamFitEstimate
import com.cogsack.app.ui.theme.CogSackTheme

/**
 * Model library: installed GGUFs with their RAM verdict, resumable downloads,
 * SAF import and deletion.
 */
@Composable
fun ModelsScreen(
    modifier: Modifier = Modifier,
    onOpenModel: (String) -> Unit = {},
    viewModel: ModelsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // `.gguf` is usually reported as application/octet-stream, so the MIME
        // type proves nothing: read the provider's display name instead.
        var name: String? = null
        var size: Long? = null
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        viewModel.importDocument(uri, name, size)
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    ModelsContent(
        state = state,
        onImport = { importLauncher.launch(arrayOf("*/*")) },
        onOpenModel = { path ->
            viewModel.markUsed(path)
            onOpenModel(path)
        },
        onRequestDelete = viewModel::requestDelete,
        onConfirmDelete = viewModel::confirmDelete,
        onCancelDelete = viewModel::cancelDelete,
        onConfirmReplace = viewModel::confirmReplace,
        onCancelReplace = viewModel::cancelReplace,
        onOpenDownload = viewModel::openDownloadDialog,
        onDismissDownload = viewModel::dismissDownloadDialog,
        onStartDownload = { url ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.startDownload(url)
        },
        onRetryDownload = viewModel::retryDownload,
        onCancelDownload = viewModel::cancelDownload,
        onLoadModel = viewModel::loadModel,
        onUnloadModel = viewModel::unloadModel,
        onDismissMessage = viewModel::dismissMessage,
        modifier = modifier
    )
}

@Composable
internal fun ModelsContent(
    state: ModelsUiState,
    onImport: () -> Unit,
    onOpenModel: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmReplace: () -> Unit,
    onCancelReplace: () -> Unit,
    onOpenDownload: () -> Unit,
    onDismissDownload: () -> Unit,
    onStartDownload: (String) -> Unit,
    onRetryDownload: (ModelRow) -> Unit,
    onCancelDownload: (ModelRow) -> Unit,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onImport) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import GGUF")
            }
            OutlinedButton(onClick = onOpenDownload) {
                Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Download")
            }
        }

        state.message?.let { message ->
            MessageBanner(message = message, onDismiss = onDismissMessage)
        }

        if (state.loading) {
            Text(
                "Scanning for models…",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
        } else if (state.rows.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text("No models yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Import a .gguf file or download one. Models stay on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.installed, key = { it.path }) { row ->
                    ModelItem(
                        row = row,
                        onOpen = { onOpenModel(row.path) },
                        onDelete = { onRequestDelete(row.path) },
                        onLoadModel = onLoadModel,
                        onUnloadModel = onUnloadModel
                    )
                }
                if (state.transfers.isNotEmpty()) {
                    item { SectionLabel("Downloads") }
                    items(state.transfers, key = { it.path }) { row ->
                        TransferItem(
                            row = row,
                            onRetry = { onRetryDownload(row) },
                            onCancel = { onCancelDownload(row) }
                        )
                    }
                }
            }
        }
    }

    state.pendingReplace?.let { pending ->
        AlertDialog(
            onDismissRequest = onCancelReplace,
            title = { Text("Replace ${pending.name}?") },
            text = { Text("A model with that name is already installed. Replacing it deletes the old file.") },
            confirmButton = { TextButton(onClick = onConfirmReplace) { Text("Replace") } },
            dismissButton = { TextButton(onClick = onCancelReplace) { Text("Cancel") } }
        )
    }

    state.deleting?.let { row ->
        AlertDialog(
            onDismissRequest = onCancelDelete,
            title = { Text("Delete ${row.name}?") },
            text = {
                Text(
                    "This removes ${formatSize(row.sizeBytes)} from this device. Downloading it again " +
                        "may take a long time — deletion cannot be undone."
                )
            },
            confirmButton = { TextButton(onClick = onConfirmDelete) { Text("Delete") } },
            dismissButton = { TextButton(onClick = onCancelDelete) { Text("Cancel") } }
        )
    }

    state.importing?.let { progress ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Importing ${progress.name}") },
            text = {
                Column {
                    LinearProgressIndicator(
                        progress = {
                            if (progress.total > 0) progress.copied.toFloat() / progress.total else 0f
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (progress.total > 0) {
                            "${formatSize(progress.copied)} of ${formatSize(progress.total)}"
                        } else {
                            formatSize(progress.copied)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            },
            confirmButton = { }
        )
    }

    if (state.downloadDialogOpen) {
        DownloadDialog(onDismiss = onDismissDownload, onStart = onStartDownload)
    }
}

@Composable
private fun DownloadDialog(onDismiss: () -> Unit, onStart: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download a model") },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("GGUF link") },
                    placeholder = { Text("https://huggingface.co/…/resolve/main/model.gguf") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    )
                )
                Text(
                    "Paste a direct .gguf link. Paste the file link from a model page — Hugging Face repo " +
                        "browsing inside the app is not available yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onStart(url) }, enabled = url.isNotBlank()) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun ModelItem(
    row: ModelRow,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "Open ${row.name}" }
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.name, style = MaterialTheme.typography.titleMedium)
                    if (row.isLoaded) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Loaded",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    "${row.quant} · ${formatSize(row.sizeBytes)} · ${row.contextLength} ctx",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                row.fit?.let { fit -> FitBadge(fit) }
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.semantics { contentDescription = "More options for ${row.name}" }
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (row.isComplete) {
                        if (row.isLoaded) {
                            DropdownMenuItem(
                                text = { Text("Unload") },
                                onClick = {
                                    menuOpen = false
                                    onUnloadModel()
                                }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Load") },
                                onClick = {
                                    menuOpen = false
                                    onLoadModel(row.path)
                                }
                            )
                        }
                    }
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FitBadge(fit: RamFitEstimate) {
    val (label, color) = when {
        !fit.fits -> "Too large for this device" to MaterialTheme.colorScheme.error
        fit.estimatedRamBytes * 10 > fit.availableRamBytes * 7 -> "Tight fit" to Amber
        else -> "Runs comfortably" to Green
    }
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(color, CircleShape)
            )
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        }
        Text(
            "needs ${formatSize(fit.estimatedRamBytes)} · ${formatSize(fit.availableRamBytes)} free · ${fit.selectedCtx} ctx",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TransferItem(
    row: ModelRow,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleSmall)
            Text(
                when (row.status) {
                    ModelStatus.FAILED -> row.error ?: "Download failed"
                    ModelStatus.PAUSED -> "Paused at ${formatSize(row.downloadedBytes)}"
                    else -> {
                        val total = if (row.totalBytes > 0) " of ${formatSize(row.totalBytes)}" else ""
                        "Downloading ${formatSize(row.downloadedBytes)}$total"
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (row.status != ModelStatus.FAILED) {
                LinearProgressIndicator(
                    progress = { row.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (row.downloadUrl != null && row.status != ModelStatus.DOWNLOADING) {
                    TextButton(onClick = onRetry) { Text("Resume") }
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun MessageBanner(message: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onDismiss) { Text("Dismiss") }
    }
}

private val Green = Color(0xFF2E7D32)
private val Amber = Color(0xFFF9A825)

internal fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) "%.1f GB".format(mb / 1024) else "%d MB".format(mb.toLong())
}

private fun previewRow(
    name: String = "qwen2.5-1.5b-instruct-q4_k_m",
    status: ModelStatus = ModelStatus.COMPLETE,
    fits: Boolean = true,
    loaded: Boolean = false,
    downloaded: Long = 986_000_000L,
    total: Long = 986_000_000L
) = ModelRow(
    path = "/data/models/$name.gguf",
    name = name,
    quant = "Q4_K_M",
    sizeBytes = total,
    contextLength = 32768,
    status = status,
    downloadedBytes = downloaded,
    totalBytes = total,
    downloadUrl = "https://example.com/$name.gguf",
    error = null,
    fit = if (status == ModelStatus.COMPLETE) {
        RamFitEstimate(
            modelSizeBytes = total,
            estimatedRamBytes = if (fits) total else 5L * 1024 * 1024 * 1024,
            availableRamBytes = 3L * 1024 * 1024 * 1024,
            fits = fits,
            recommendation = ""
        )
    } else {
        null
    },
    isLoaded = loaded
)

@Preview(showBackground = true)
@Composable
private fun ModelsEmptyPreview() {
    CogSackTheme {
        ModelsContent(
            state = ModelsUiState(loading = false),
            onImport = {}, onOpenModel = {}, onRequestDelete = {}, onConfirmDelete = {},
            onCancelDelete = {}, onConfirmReplace = {}, onCancelReplace = {}, onOpenDownload = {},
            onDismissDownload = {}, onStartDownload = {}, onRetryDownload = {}, onCancelDownload = {},
            onLoadModel = {}, onUnloadModel = {}, onDismissMessage = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ModelsListPreview() {
    CogSackTheme {
        ModelsContent(
            state = ModelsUiState(
                loading = false,
                rows = listOf(
                    previewRow(loaded = true),
                    previewRow(name = "llama-3.2-3b-instruct-q4_k_m", fits = false),
                    previewRow(
                        name = "gemma-3-4b-it-q4_k_m",
                        status = ModelStatus.DOWNLOADING,
                        downloaded = 420_000_000L,
                        total = 2_400_000_000L
                    )
                )
            ),
            onImport = {}, onOpenModel = {}, onRequestDelete = {}, onConfirmDelete = {},
            onCancelDelete = {}, onConfirmReplace = {}, onCancelReplace = {}, onOpenDownload = {},
            onDismissDownload = {}, onStartDownload = {}, onRetryDownload = {}, onCancelDownload = {},
            onLoadModel = {}, onUnloadModel = {}, onDismissMessage = {}
        )
    }
}
