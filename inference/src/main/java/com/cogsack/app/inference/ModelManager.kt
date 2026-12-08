package com.cogsack.app.inference

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ModelMetadata(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val architecture: String = "unknown",
    val modelName: String = "unknown",
    val fileType: String = "unknown",
    val blockCount: Int = 0,
    val contextLength: Int = 2048,
    val headCount: Int = 0,
    val headCountKv: Int = 0,
    val embeddingLength: Int = 0,
    val nCtx: Int = 2048,
    val nThreads: Int = 4,
    /** The model's own Jinja chat template from GGUF metadata, if it ships one. */
    val chatTemplate: String? = null
)

data class RamFitEstimate(
    val modelSizeBytes: Long,
    val estimatedRamBytes: Long,
    val availableRamBytes: Long,
    val fits: Boolean,
    val recommendation: String
)

class ModelManager(private val context: Context) : ModelCatalog, ModelFiles {

    private val modelsDir: File = File(context.filesDir, "models")

    init {
        modelsDir.mkdirs()
    }

    override fun modelsDir(): File = modelsDir

    override fun listModels(): List<ModelMetadata> {
        return modelsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".gguf", ignoreCase = true)
        }?.map { file ->
            val header = parseGgufHeader(file)
            ModelMetadata(
                path = file.absolutePath,
                name = file.nameWithoutExtension,
                sizeBytes = file.length(),
                architecture = header.architecture,
                modelName = header.modelName,
                fileType = header.fileType,
                blockCount = header.blockCount,
                contextLength = header.contextLength,
                headCount = header.headCount,
                headCountKv = header.headCountKv,
                embeddingLength = header.embeddingLength,
                nCtx = header.contextLength.coerceAtLeast(2048),
                nThreads = Runtime.getRuntime().availableProcessors(),
                chatTemplate = header.chatTemplate
            )
        } ?: emptyList()
    }

    /**
     * Copies a picked document into the models directory.
     *
     * The copy lands in `<name>.gguf.part` and is renamed only after the GGUF magic
     * validates, so an interrupted or bogus import can never leave a half-written
     * file that llama.cpp would try to mmap. Free space is checked against the
     * provider's reported size when it gives one.
     */
    override suspend fun importModel(
        uri: Uri,
        displayName: String?,
        sizeHint: Long?,
        overwrite: Boolean,
        onProgress: (copied: Long, total: Long) -> Unit
    ): ImportOutcome = withContext(Dispatchers.IO) {
        val fileName = sanitizeFileName(displayName)
            ?: return@withContext ImportOutcome.Failed("That file has no usable name.")
        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            return@withContext ImportOutcome.Failed("Only .gguf files can be imported.")
        }

        val destFile = File(modelsDir, fileName)
        if (destFile.exists() && !overwrite) return@withContext ImportOutcome.Exists

        if (sizeHint != null && sizeHint > modelsDir.usableSpace) {
            return@withContext ImportOutcome.Failed(
                "Not enough free space: the file needs ${sizeHint / MB} MB."
            )
        }

        val partFile = File(modelsDir, "$fileName.part")
        partFile.delete()
        try {
            val total = sizeHint ?: -1L
            var copied = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                partFile.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        onProgress(copied, total)
                    }
                }
            } ?: return@withContext ImportOutcome.Failed("The file could not be opened.")

            val header = parseGgufHeader(partFile)
            if (header.version == 0) {
                partFile.delete()
                return@withContext ImportOutcome.Failed("That file is not a GGUF model.")
            }

            if (destFile.exists() && !destFile.delete()) {
                partFile.delete()
                return@withContext ImportOutcome.Failed("Could not replace the existing model.")
            }
            if (!partFile.renameTo(destFile)) {
                partFile.delete()
                return@withContext ImportOutcome.Failed("Could not finish writing the model.")
            }

            ImportOutcome.Success(
                metadata = metadataOf(destFile, header),
                replacedExisting = overwrite
            )
        } catch (e: Exception) {
            partFile.delete()
            ImportOutcome.Failed(e.message ?: "Import failed.")
        }
    }

    private fun metadataOf(file: File, header: GgufHeader): ModelMetadata = ModelMetadata(
        path = file.absolutePath,
        name = file.nameWithoutExtension,
        sizeBytes = file.length(),
        architecture = header.architecture,
        modelName = header.modelName,
        fileType = header.fileType,
        blockCount = header.blockCount,
        contextLength = header.contextLength,
        headCount = header.headCount,
        headCountKv = header.headCountKv,
        embeddingLength = header.embeddingLength,
        nCtx = header.contextLength.coerceAtLeast(2048),
        nThreads = Runtime.getRuntime().availableProcessors(),
        chatTemplate = header.chatTemplate
    )

    /** `Model-Q4_K_M.gguf` stays; anything that could escape `models/` does not. */
    private fun sanitizeFileName(raw: String?): String? {
        val name = raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()
        if (name.isNullOrEmpty()) return null
        val cleaned = name.replace(Regex("[\\\\/\\u0000-\\u001F]"), "_")
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val MB = 1024L * 1024L
    }

    override fun deleteModel(path: String): Boolean {
        return try {
            File(path).delete()
        } catch (e: Exception) {
            false
        }
    }

    fun estimateRamFit(modelSizeBytes: Long, availableRamBytes: Long): RamFitEstimate {
        // Estimate: model size * 1.2 for overhead (context, KV cache, etc.)
        val estimatedRam = (modelSizeBytes * 1.2).toLong()
        val fits = estimatedRam <= availableRamBytes
        val recommendation = when {
            fits && estimatedRam < availableRamBytes * 0.5 -> "Comfortable fit"
            fits -> "Fits with limited headroom"
            else -> "Too large for available RAM"
        }
        return RamFitEstimate(
            modelSizeBytes = modelSizeBytes,
            estimatedRamBytes = estimatedRam,
            availableRamBytes = availableRamBytes,
            fits = fits,
            recommendation = recommendation
        )
    }

    /**
     * Estimates RAM fit using ActivityManager.MemoryInfo plus GGUF model metadata.
     *
     * Formula:
     *   model_size + kv_cache_fp16(n_ctx, embedding_length) + runtime_buffer(~200MB)
     *   Warning threshold: estimated > 70% of available RAM
     */
    fun estimateRamFitWithMetadata(metadata: ModelMetadata, memoryInfo: ActivityManager.MemoryInfo): RamFitEstimate {
        val availableRam = memoryInfo.availMem
        val modelSize = metadata.sizeBytes

        // FP16 KV cache: 2 bytes per token per layer, 2 layers (K + V), block_count layers
        // Approximation: embedding_length * 2 bytes * n_ctx * block_count
        val kvCacheBytes = (metadata.embeddingLength.toLong() * 2 * metadata.nCtx * metadata.blockCount).coerceAtLeast(0)
        val runtimeBuffer = 200L * 1024 * 1024 // ~200 MB

        val estimatedRam = modelSize + kvCacheBytes + runtimeBuffer
        val fits = estimatedRam <= availableRam
        val pctUsed = if (availableRam > 0) (estimatedRam.toDouble() / availableRam) * 100.0 else 0.0

        val recommendation = when {
            !fits -> "Too large for available RAM (needs ${formatBytes(estimatedRam)}, have ${formatBytes(availableRam)})"
            pctUsed > 70.0 -> "Fits but exceeds 70% of available RAM — may cause OOM under load"
            pctUsed > 50.0 -> "Fits with moderate headroom"
            else -> "Comfortable fit"
        }

        return RamFitEstimate(
            modelSizeBytes = modelSize,
            estimatedRamBytes = estimatedRam,
            availableRamBytes = availableRam,
            fits = fits,
            recommendation = recommendation
        )
    }

    /** Fit estimate against the memory this device reports right now. */
    override fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate =
        estimateRamFitWithMetadata(metadata, memoryInfo())

    fun getAvailableRam(): Long = memoryInfo().availMem

    fun getTotalRam(): Long = memoryInfo().totalMem

    private fun memoryInfo(): ActivityManager.MemoryInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info
    }

    private fun formatBytes(bytes: Long): String {
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var size = bytes.toDouble()
        var unitIdx = 0
        while (size >= 1024.0 && unitIdx < units.size - 1) {
            size /= 1024.0
            unitIdx++
        }
        return "%.2f %s".format(size, units[unitIdx])
    }
}
