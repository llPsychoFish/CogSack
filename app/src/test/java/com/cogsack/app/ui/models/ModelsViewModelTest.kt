package com.cogsack.app.ui.models

import android.net.Uri
import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ModelEntity
import com.cogsack.app.data.model.ModelStatus
import com.cogsack.app.data.repository.ModelRepository
import com.cogsack.app.download.DownloadStarter
import com.cogsack.app.inference.ImportOutcome
import com.cogsack.app.inference.DefaultModelLoader
import com.cogsack.app.inference.LlamaEngine
import com.cogsack.app.inference.ModelCatalog
import com.cogsack.app.inference.ModelFiles
import com.cogsack.app.inference.ModelInfo
import com.cogsack.app.inference.ModelMetadata
import com.cogsack.app.inference.NativeApi
import com.cogsack.app.inference.RamFitEstimate
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelsViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- fakes -------------------------------------------------------------

    private class FakeModelRepository : ModelRepository {
        private val state = MutableStateFlow<List<ModelEntity>>(emptyList())
        val removed = mutableListOf<String>()

        val rows get() = state.value

        override fun observeAll(): Flow<List<ModelEntity>> = state

        override suspend fun all(): List<ModelEntity> = state.value

        override suspend fun get(path: String): ModelEntity? =
            state.value.firstOrNull { it.path == path }

        override suspend fun put(model: ModelEntity) {
            state.value = state.value.filterNot { it.path == model.path } + model
        }

        override suspend fun remove(path: String) {
            removed += path
            state.value = state.value.filterNot { it.path == path }
        }

        override suspend fun markUsed(path: String) {
            state.value = state.value.map { if (it.path == path) it.copy(lastUsedAt = 99L) else it }
        }

        override suspend fun updateDownload(
            path: String,
            status: ModelStatus,
            downloadedBytes: Long,
            totalBytes: Long,
            error: String?
        ) {
            state.value = state.value.map {
                if (it.path == path) {
                    it.copy(
                        downloadStatus = status.storage,
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes,
                        downloadError = error
                    )
                } else {
                    it
                }
            }
        }
    }

    private class FakeModelFiles(var disk: List<ModelMetadata> = emptyList()) : ModelFiles {
        var dir: File = File("/models")
        val deleted = mutableListOf<String>()
        var deleteSucceeds = true

        override fun modelsDir(): File = dir
        override fun listModels(): List<ModelMetadata> = disk
        override suspend fun importModel(
            uri: Uri,
            displayName: String?,
            sizeHint: Long?,
            overwrite: Boolean,
            onProgress: (Long, Long) -> Unit
        ): ImportOutcome = ImportOutcome.Failed("not used in this test")
        override fun deleteModel(path: String): Boolean {
            deleted += path
            if (!deleteSucceeds) return false
            disk = disk.filterNot { it.path == path }
            return true
        }
    }

    private class FakeCatalog(
        var fit: RamFitEstimate = RamFitEstimate(
            modelSizeBytes = 1_000L,
            estimatedRamBytes = 1_400L,
            availableRamBytes = 4_000L,
            fits = true,
            recommendation = ""
        ),
        private val disk: List<ModelMetadata> = emptyList()
    ) : ModelCatalog {
        override fun listModels(): List<ModelMetadata> = disk
        override fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate = fit
    }

    private class FakeStarter : DownloadStarter {
        val started = mutableListOf<Triple<String, String, String?>>()
        val cancelled = mutableListOf<String>()

        override fun start(url: String, destinationPath: String, expectedSha256: String?) {
            started += Triple(url, destinationPath, expectedSha256)
        }

        override fun cancel(destinationPath: String) {
            cancelled += destinationPath
        }
    }

    private open class NoopNative(private val loadOk: Boolean = true) : NativeApi {
        override fun loadModel(path: String, nCtx: Int): Boolean = loadOk
        override fun generate(prompt: String, maxTokens: Int): String = ""
        override fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String): String = ""
        override fun generateStreaming(
            prompt: String,
            maxTokens: Int,
            grammar: String,
            onToken: (String) -> Unit
        ): Int = 0
        override fun cancel() = Unit
        override fun unload() = Unit
        override fun stats(): String = "{}"
        override fun nativeLastError(): Int = 0
    }

    private fun metadata(name: String = "tiny", path: String = "/models/tiny.gguf") = ModelMetadata(
        path = path,
        name = name,
        sizeBytes = 1_000L,
        fileType = "Q4_K_M",
        contextLength = 2048
    )

    private fun viewModel(
        repository: FakeModelRepository = FakeModelRepository(),
        files: FakeModelFiles = FakeModelFiles(),
        catalog: FakeCatalog = FakeCatalog(),
        starter: FakeStarter = FakeStarter(),
        engine: LlamaEngine = LlamaEngine(NoopNative())
    ) = ModelsViewModel(
        repository = repository,
        catalog = catalog,
        files = files,
        engine = engine,
        modelLoader = DefaultModelLoader(engine, catalog),
        downloads = starter,
        clock = Clock { 1_000L }
    )

    private fun await(vm: ModelsViewModel, predicate: (ModelsUiState) -> Boolean): ModelsUiState =
        runBlocking { withTimeout(5_000) { vm.state.first(predicate) } }

    // ---- tests -------------------------------------------------------------

    @Test
    fun refreshImportsFilesFoundOnDisk() {
        val files = FakeModelFiles(disk = listOf(metadata()))
        val repository = FakeModelRepository()

        val state = await(viewModel(repository = repository, files = files)) { it.rows.isNotEmpty() }

        assertEquals(1, repository.rows.size)
        assertEquals("Q4_K_M", state.rows.single().quant)
        assertEquals(ModelStatus.COMPLETE, state.rows.single().status)
        assertTrue(state.rows.single().fit!!.fits)
        assertFalse(state.loading)
    }

    @Test
    fun refreshDropsRowsWhoseFileDisappeared() {
        val repository = FakeModelRepository()
        runBlocking {
            repository.put(
                ModelEntity(
                    path = "/models/gone.gguf",
                    name = "gone",
                    sizeBytes = 10,
                    addedAt = 1L
                )
            )
        }
        val files = FakeModelFiles(disk = listOf(metadata()))

        // The scan removes the orphan first, then inserts the file it found.
        val state = await(viewModel(repository = repository, files = files)) { state ->
            state.rows.any { it.path == "/models/tiny.gguf" }
        }

        assertEquals(listOf("/models/tiny.gguf"), state.rows.map { it.path })
        assertTrue(repository.removed.contains("/models/gone.gguf"))
    }

    @Test
    fun refreshKeepsAnInFlightDownloadRow() {
        val repository = FakeModelRepository()
        runBlocking {
            repository.put(
                ModelEntity(
                    path = "/models/big.gguf",
                    name = "big",
                    sizeBytes = 0,
                    addedAt = 1L,
                    downloadStatus = ModelStatus.DOWNLOADING.storage
                )
            )
        }

        // The .part file is not a model yet, so a disk scan must not drop the row.
        val state = await(viewModel(repository = repository, files = FakeModelFiles())) { !it.loading }

        assertEquals(listOf("/models/big.gguf"), state.transfers.map { it.path })
    }

    @Test
    fun deleteUnloadsTheEngineThenRemovesFileAndRow() {
        val file = File.createTempFile("cogsack-model", ".gguf").apply { writeBytes(ByteArray(4)) }
        val repository = FakeModelRepository()
        val files = FakeModelFiles(disk = listOf(metadata(path = file.absolutePath)))
        files.dir = file.parentFile!!
        val native = NoopNative()
        val engine = LlamaEngine(native)
        runBlocking { engine.loadModel(ModelInfo(file.absolutePath)) }

        val vm = viewModel(repository = repository, files = files, engine = engine)
        await(vm) { it.rows.isNotEmpty() }

        vm.requestDelete(file.absolutePath)
        vm.confirmDelete()

        val state = await(vm) { it.rows.isEmpty() && it.message != null }
        assertFalse(engine.isModelLoaded())
        assertTrue(files.deleted.contains(file.absolutePath))
        assertTrue(state.message!!.contains("deleted"))
        file.delete()
    }

    @Test
    fun failedDeleteKeepsTheRowAndSaysSo() {
        // A file that survives the delete attempt must stay in the library.
        val file = File.createTempFile("cogsack-locked", ".gguf").apply { writeBytes(ByteArray(4)) }
        val repository = FakeModelRepository()
        val files = FakeModelFiles(disk = listOf(metadata(path = file.absolutePath)))
            .apply { deleteSucceeds = false }
        val vm = viewModel(repository = repository, files = files)
        await(vm) { it.rows.isNotEmpty() }

        vm.requestDelete(file.absolutePath)
        vm.confirmDelete()

        val state = await(vm) { it.message != null }
        assertTrue(state.message!!.contains("Could not delete"))
        assertEquals(listOf(file.absolutePath), state.rows.map { it.path })
        file.delete()
    }

    @Test
    fun downloadRejectsLinksThatAreNotGguf() {
        val starter = FakeStarter()
        val repository = FakeModelRepository()
        val vm = viewModel(repository = repository, starter = starter)

        vm.startDownload("https://example.com/weights.bin")

        assertEquals(emptyList<Any>(), starter.started)
        assertTrue(repository.rows.isEmpty())
        val state = await(vm) { it.message != null }
        assertTrue(state.message!!.contains(".gguf"))
    }

    @Test
    fun downloadCreatesADownloadingRowAndStartsTheService() {
        val starter = FakeStarter()
        val repository = FakeModelRepository()
        val files = FakeModelFiles().apply { dir = File("/models") }
        val vm = viewModel(repository = repository, files = files, starter = starter)

        vm.startDownload("https://example.com/tiny-Q4_K_M.gguf")

        val state = await(vm) { it.rows.isNotEmpty() }
        assertEquals(ModelStatus.DOWNLOADING, state.rows.single().status)
        assertEquals(1, starter.started.size)
        assertEquals("tiny-Q4_K_M.gguf", File(starter.started.single().second).name)
        assertFalse(state.downloadDialogOpen)
    }

    @Test
    fun cancellingADownloadForwardsToTheService() {
        val starter = FakeStarter()
        val vm = viewModel(starter = starter)
        val row = ModelRow(
            path = "/models/big.gguf",
            name = "big",
            quant = "Q4_K_M",
            sizeBytes = 0,
            contextLength = 0,
            status = ModelStatus.DOWNLOADING,
            downloadedBytes = 1,
            totalBytes = 2,
            downloadUrl = "https://example.com/big.gguf",
            error = null,
            fit = null,
            isLoaded = false
        )

        vm.cancelDownload(row)

        assertEquals(listOf("/models/big.gguf"), starter.cancelled)
    }

    @Test
    fun retryResumesFromTheStoredRow() {
        val starter = FakeStarter()
        val vm = viewModel(starter = starter)
        val row = ModelRow(
            path = "/models/big.gguf",
            name = "big",
            quant = "Q4_K_M",
            sizeBytes = 0,
            contextLength = 0,
            status = ModelStatus.PAUSED,
            downloadedBytes = 512,
            totalBytes = 2_048,
            downloadUrl = "https://example.com/big.gguf",
            error = null,
            fit = null,
            isLoaded = false
        )

        vm.retryDownload(row)

        assertEquals("https://example.com/big.gguf", starter.started.single().first)
        assertNull(starter.started.single().third)
    }

    @Test
    fun loadedModelIsMarkedInTheList() {
        val file = File.createTempFile("cogsack-loaded", ".gguf")
        val engine = LlamaEngine(NoopNative())
        runBlocking { engine.loadModel(ModelInfo(file.absolutePath)) }
        val files = FakeModelFiles(disk = listOf(metadata(path = file.absolutePath)))

        val state = await(viewModel(files = files, engine = engine)) { it.rows.isNotEmpty() }

        assertTrue(state.rows.single().isLoaded)
        file.delete()
    }

    @Test
    fun loadModelRejectsOversizedModelViaSharedPolicy() {
        val file = File.createTempFile("cogsack-big", ".gguf")
        val meta = metadata(path = file.absolutePath, name = "big-model")
        val files = FakeModelFiles(disk = listOf(meta))
        val catalog = FakeCatalog(
            disk = listOf(meta),
            fit = RamFitEstimate(
                modelSizeBytes = 2_000_000_000L,
                estimatedRamBytes = 2_200_000_000L,
                availableRamBytes = 1_000_000_000L,
                fits = false,
                recommendation = "Too large for available RAM at ctx=512",
                selectedCtx = 512
            )
        )
        val native = object : NoopNative() {
            var loadCalls = 0
            override fun loadModel(path: String, nCtx: Int): Boolean {
                loadCalls++
                return true
            }
        }
        val vm = viewModel(files = files, catalog = catalog, engine = LlamaEngine(native))
        await(vm) { it.rows.isNotEmpty() }

        vm.loadModel(file.absolutePath)

        val state = await(vm) { it.message != null }
        assertTrue(state.message!!.contains("Not enough available memory"))
        assertEquals(0, native.loadCalls)
        file.delete()
    }
}
