package com.cogsack.app.ui.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ModelEntity
import com.cogsack.app.data.model.ModelStatus
import com.cogsack.app.data.repository.ModelRepository
import com.cogsack.app.download.DownloadStarter
import com.cogsack.app.inference.EngineState
import com.cogsack.app.inference.ImportOutcome
import com.cogsack.app.inference.LlamaEngine
import com.cogsack.app.inference.LoadResult
import com.cogsack.app.inference.ModelCatalog
import com.cogsack.app.inference.ModelFiles
import com.cogsack.app.inference.ModelLoader
import com.cogsack.app.inference.RamFitEstimate
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the model library, with the RAM verdict computed at read time. */
data class ModelRow(
    val path: String,
    val name: String,
    val quant: String,
    val sizeBytes: Long,
    val contextLength: Int,
    val status: ModelStatus,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val downloadUrl: String?,
    val error: String?,
    val fit: RamFitEstimate?,
    val isLoaded: Boolean
) {
    val isComplete: Boolean get() = status == ModelStatus.COMPLETE
    val progress: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

data class ImportProgress(val name: String, val copied: Long, val total: Long)

data class PendingImport(val uri: Uri, val name: String, val sizeHint: Long?)

data class ModelsUiState(
    val rows: List<ModelRow> = emptyList(),
    val loading: Boolean = true,
    val importing: ImportProgress? = null,
    val pendingReplace: PendingImport? = null,
    val deleting: ModelRow? = null,
    val downloadDialogOpen: Boolean = false,
    val message: String? = null
) {
    val installed: List<ModelRow> get() = rows.filter { it.isComplete }
    val transfers: List<ModelRow> get() = rows.filterNot { it.isComplete }
}

/**
 * The model library: scans the filesystem into Room on start, imports documents,
 * deletes files (unloading the engine first) and hands URLs to the download service.
 */
@HiltViewModel
class ModelsViewModel @Inject constructor(
    private val repository: ModelRepository,
    private val catalog: ModelCatalog,
    private val files: ModelFiles,
    private val engine: LlamaEngine,
    private val modelLoader: ModelLoader,
    private val downloads: DownloadStarter,
    private val clock: Clock
) : ViewModel() {

    private val _state = MutableStateFlow(ModelsUiState())
    val state: StateFlow<ModelsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(repository.observeAll(), modelLoader.stateFlow) { rows, engineState ->
                val loadedPath = (engineState as? EngineState.Loaded)?.modelPath
                rows.map { it.toRow(loadedPath) }
            }.collect { mapped ->
                _state.update { current -> current.copy(rows = mapped, loading = false) }
            }
        }
        viewModelScope.launch { refreshFromDisk() }
    }

    /** Pull-to-refresh: filesystem wins, both for new files and deleted ones. */
    fun refresh() {
        viewModelScope.launch { refreshFromDisk() }
    }

    private suspend fun refreshFromDisk() {
        val onDisk = withContext(Dispatchers.IO) { files.listModels() }
        val stored = repository.all()
        val diskPaths = onDisk.map { it.path }.toSet()

        // Rows whose file disappeared (deleted via adb, or an aborted import).
        stored.filter { it.downloadStatus == ModelStatus.COMPLETE.storage && it.path !in diskPaths }
            .forEach { repository.remove(it.path) }

        val knownPaths = stored.map { it.path }.toSet()
        onDisk.filter { it.path !in knownPaths }
            .forEach { repository.put(it.toEntity(clock.nowMillis())) }

        _state.update { it.copy(loading = false) }
    }

    fun importDocument(uri: Uri, displayName: String?, sizeHint: Long?) {
        if (_state.value.importing != null) return
        val name = displayName?.substringAfterLast('/')?.trim().orEmpty()
        if (!name.endsWith(".gguf", ignoreCase = true)) {
            showMessage("Only .gguf files can be imported.")
            return
        }
        val exists = files.modelsDir().listFiles()?.any { it.name.equals(name, ignoreCase = true) } == true
        if (exists) {
            _state.update { it.copy(pendingReplace = PendingImport(uri, name, sizeHint)) }
            return
        }
        performImport(uri, name, sizeHint, overwrite = false)
    }

    fun confirmReplace() {
        val pending = _state.value.pendingReplace ?: return
        performImport(pending.uri, pending.name, pending.sizeHint, overwrite = true)
    }

    fun cancelReplace() {
        _state.update { it.copy(pendingReplace = null) }
    }

    private fun performImport(uri: Uri, name: String, sizeHint: Long?, overwrite: Boolean) {
        viewModelScope.launch {
            _state.update {
                it.copy(importing = ImportProgress(name, 0, sizeHint ?: 0), pendingReplace = null)
            }
            val outcome = try {
                files.importModel(uri, name, sizeHint, overwrite) { copied, total ->
                    _state.update { current ->
                        current.copy(importing = ImportProgress(name, copied, total))
                    }
                }
            } catch (e: Exception) {
                ImportOutcome.Failed(e.message ?: "Import failed.")
            }
            when (outcome) {
                is ImportOutcome.Success -> {
                    repository.put(outcome.metadata.toEntity(clock.nowMillis()))
                    showMessage("${outcome.metadata.name} imported.")
                }
                ImportOutcome.Exists -> showMessage("$name is already installed.")
                is ImportOutcome.Failed -> showMessage(outcome.reason)
            }
            _state.update { it.copy(importing = null) }
        }
    }

    fun requestDelete(path: String) {
        _state.update { current -> current.copy(deleting = current.rows.firstOrNull { it.path == path }) }
    }

    fun cancelDelete() {
        _state.update { it.copy(deleting = null) }
    }

    fun confirmDelete() {
        val row = _state.value.deleting ?: return
        viewModelScope.launch {
            // Deleting a file llama.cpp has mmap'd is undefined behaviour.
            if ((engine.state as? EngineState.Loaded)?.modelPath == row.path) {
                engine.unload()
            }
            val deletedOnDisk = withContext(Dispatchers.IO) { files.deleteModel(row.path) }
            if (deletedOnDisk || !File(row.path).exists()) {
                repository.remove(row.path)
                showMessage("${row.name} deleted.")
            } else {
                showMessage("Could not delete ${row.name}.")
            }
            _state.update { it.copy(deleting = null) }
        }
    }

    /** Loads the model into the engine through the shared [ModelLoader] policy. */
    fun loadModel(path: String) {
        val row = _state.value.rows.firstOrNull { it.path == path } ?: return
        viewModelScope.launch {
            showMessage("Loading ${row.name}...")
            val metadata = catalog.listModels().firstOrNull { it.path == path }
            if (metadata == null) {
                showMessage("Model file not found for ${row.name}.")
                return@launch
            }
            when (val result = modelLoader.loadModel(metadata)) {
                is LoadResult.Success -> {
                    showMessage("${row.name} loaded (ctx=${result.selectedCtx}).")
                }
                is LoadResult.Failure -> {
                    showMessage(result.message)
                }
            }
        }
    }

    /** Unloads the currently loaded model. */
    fun unloadModel() {
        viewModelScope.launch {
            modelLoader.unload()
            showMessage("Model unloaded.")
        }
    }

    fun openDownloadDialog() {
        _state.update { it.copy(downloadDialogOpen = true) }
    }

    fun dismissDownloadDialog() {
        _state.update { it.copy(downloadDialogOpen = false) }
    }

    /**
     * v1 accepts a direct `.gguf` link. Hugging Face repo resolution (listing a
     * repo's files and letting the user pick) is not implemented yet, so the
     * dialog says so instead of failing mysteriously on a repo id.
     */
    fun startDownload(rawUrl: String) {
        val url = rawUrl.trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            showMessage("Enter an http(s) link to a .gguf file.")
            return
        }
        val fileName = url.substringAfterLast('/').substringBefore('?')
        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            showMessage("The link must point at a .gguf file. Open the model page and copy its file link.")
            return
        }
        val destination = File(files.modelsDir(), fileName)
        if (destination.exists()) {
            showMessage("$fileName is already installed.")
            return
        }

        viewModelScope.launch {
            repository.put(
                ModelEntity(
                    path = destination.absolutePath,
                    name = fileName.removeSuffix(".gguf"),
                    sizeBytes = 0L,
                    addedAt = clock.nowMillis(),
                    downloadUrl = url,
                    downloadStatus = ModelStatus.DOWNLOADING.storage
                )
            )
            downloads.start(url, destination.absolutePath, null)
            _state.update { it.copy(downloadDialogOpen = false) }
        }
    }

    /** Resumes a paused/failed transfer from its `.part` file. */
    fun retryDownload(row: ModelRow) {
        val url = row.downloadUrl ?: return
        viewModelScope.launch {
            repository.updateDownload(row.path, ModelStatus.DOWNLOADING, row.downloadedBytes, row.totalBytes)
            downloads.start(url, row.path, null)
        }
    }

    fun cancelDownload(row: ModelRow) {
        downloads.cancel(row.path)
    }

    fun markUsed(path: String) {
        viewModelScope.launch { repository.markUsed(path) }
    }

    fun dismissMessage() {
        _state.update { it.copy(message = null) }
    }

    private fun showMessage(text: String) {
        _state.update { it.copy(message = text) }
    }

    private fun ModelEntity.toRow(
        loadedPath: String? = (modelLoader.state as? EngineState.Loaded)?.modelPath
    ): ModelRow {
        val status = ModelStatus.fromStorage(downloadStatus)
        return ModelRow(
            path = path,
            name = name,
            quant = fileType,
            sizeBytes = sizeBytes,
            contextLength = contextLength,
            status = status,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            downloadUrl = downloadUrl,
            error = downloadError,
            fit = if (status == ModelStatus.COMPLETE) catalog.estimateRamFit(toMetadata()) else null,
            isLoaded = loadedPath == path
        )
    }
}
