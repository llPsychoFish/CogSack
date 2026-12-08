package com.cogsack.app.inference

import android.app.ActivityManager
import android.content.Context
import java.io.File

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

class ModelManager(private val context: Context) : ModelCatalog {

    private val modelsDir: File = File(context.filesDir, "models")

    init {
        modelsDir.mkdirs()
    }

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

    fun importModel(uri: android.net.Uri): ModelMetadata? {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return null
            val fileName = uri.lastPathSegment ?: "model.gguf"
            val destFile = File(modelsDir, fileName)
            inputStream.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            val header = parseGgufHeader(destFile)
            ModelMetadata(
                path = destFile.absolutePath,
                name = destFile.nameWithoutExtension,
                sizeBytes = destFile.length(),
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
        } catch (e: Exception) {
            null
        }
    }

    fun deleteModel(path: String): Boolean {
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
