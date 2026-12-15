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
    val recommendation: String,
    val selectedCtx: Int = 2048,
    val lowMemory: Boolean = false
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
            metadataOf(file, parseGgufHeader(file))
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
        fileType = resolveFileType(header.fileType, file.nameWithoutExtension),
        blockCount = header.blockCount,
        contextLength = header.contextLength,
        headCount = header.headCount,
        headCountKv = header.headCountKv,
        embeddingLength = header.embeddingLength,
        // Cap default runtime context to 4096 so 32K/128K models don't blow mobile KV-cache RAM.
        nCtx = header.contextLength.coerceIn(DEFAULT_MIN_RUNTIME_CTX, DEFAULT_MAX_RUNTIME_CTX),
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

    companion object {
        private const val MB = 1024L * 1024L
        private const val KB = 1024L
        private const val DEFAULT_MIN_RUNTIME_CTX = 2048
        private const val DEFAULT_MAX_RUNTIME_CTX = 4096
        internal const val SAFE_RAM_FRACTION = 0.85
        val DEFAULT_CONTEXT_CANDIDATES = listOf(4096, 2048, 1024, 512)

        private fun safeAdd(a: Long, b: Long): Long {
            if (a <= 0L) return b.coerceAtLeast(0L)
            if (b <= 0L) return a
            return if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
        }

        private fun safeMul(a: Long, b: Long): Long {
            if (a <= 0L || b <= 0L) return 0L
            return if (a > Long.MAX_VALUE / b) Long.MAX_VALUE else a * b
        }

        /**
         * Overflow-safe KV-cache estimate accounting for Grouped-Query Attention:
         *   2 * nCtx * blockCount * headCountKv * headDimension * bytesPerElement
         * where headDimension = embeddingLength / headCount.
         * Falls back to MHA (effectiveKvWidth = embeddingLength) when head metadata is missing.
         */
        fun estimateKvCacheBytes(
            metadata: ModelMetadata,
            nCtx: Int = metadata.nCtx,
            kvCacheType: KvCacheType = KvCacheType.FP16
        ): Long {
            if (nCtx <= 0 || metadata.blockCount <= 0 || metadata.embeddingLength <= 0) return 0L
            val effectiveKvWidth: Long = if (metadata.headCount > 0 && metadata.headCountKv > 0) {
                val headDim = metadata.embeddingLength.toLong() / metadata.headCount.toLong()
                if (headDim <= 0L) return 0L
                safeMul(metadata.headCountKv.toLong(), headDim)
            } else {
                metadata.embeddingLength.toLong()
            }

            // 2 tensors (K + V) * nCtx * blockCount * effectiveKvWidth
            val elements = safeMul(
                safeMul(2L, nCtx.toLong()),
                safeMul(metadata.blockCount.toLong(), effectiveKvWidth)
            )
            if (elements == Long.MAX_VALUE) return Long.MAX_VALUE
            val scaled = elements.toDouble() * kvCacheType.bytesPerElement
            return if (scaled >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else scaled.toLong()
        }

        /**
         * Estimates non-KV runtime allocations: llama.cpp compute/scratch buffers
         * plus context/batch (n_batch=512) and Android runtime headroom.
         */
        fun estimateRuntimeBufferBytes(nCtx: Int): Long {
            val ctx = nCtx.coerceAtLeast(0).toLong()
            val contextAndBatch = safeAdd(32L * MB, safeMul(ctx, 8L * KB))
            val computeAndHost = 128L * MB
            return safeAdd(computeAndHost, contextAndBatch)
        }

        /**
         * Pure RAM-fit calculation against [availableRamBytes] and [lowMemory].
         * Rejects loads above 85% of available RAM (or when Android reports lowMemory)
         * so LMKD does not kill or reboot the device; warns above 70%.
         */
        fun estimateRamFit(
            metadata: ModelMetadata,
            availableRamBytes: Long,
            lowMemory: Boolean = false,
            nCtx: Int = metadata.nCtx,
            kvCacheType: KvCacheType = KvCacheType.FP16
        ): RamFitEstimate {
            val modelSize = metadata.sizeBytes.coerceAtLeast(0L)
            val kvCacheBytes = estimateKvCacheBytes(metadata, nCtx, kvCacheType)
            val runtimeBuffer = estimateRuntimeBufferBytes(nCtx)

            val estimatedRam = safeAdd(safeAdd(modelSize, kvCacheBytes), runtimeBuffer)
            val safeBudget = (availableRamBytes.coerceAtLeast(0L) * SAFE_RAM_FRACTION).toLong()
            val fits = !lowMemory && availableRamBytes > 0 && estimatedRam <= safeBudget
            val pctUsed = if (availableRamBytes > 0) (estimatedRam.toDouble() / availableRamBytes) * 100.0 else 100.0

            val recommendation = when {
                lowMemory -> "System is currently in low-memory state"
                !fits -> "Too large for available RAM at ctx=$nCtx (needs ${formatBytes(estimatedRam)}, safe budget ${formatBytes(safeBudget)})"
                pctUsed > 70.0 -> "Fits at ctx=$nCtx but exceeds 70% of available RAM — may cause OOM under load"
                pctUsed > 50.0 -> "Fits with moderate headroom (ctx=$nCtx)"
                else -> "Comfortable fit (ctx=$nCtx)"
            }

            return RamFitEstimate(
                modelSizeBytes = modelSize,
                estimatedRamBytes = estimatedRam,
                availableRamBytes = availableRamBytes,
                fits = fits,
                recommendation = recommendation,
                selectedCtx = nCtx,
                lowMemory = lowMemory
            )
        }

        /**
         * Picks the largest context length from [candidateContexts] (capped by the model's
         * supported context length) that fits safely within [availableRamBytes].
         * If none fit, returns the smallest candidate's estimate so callers can report the floor.
         */
        fun selectContextAndEstimate(
            metadata: ModelMetadata,
            availableRamBytes: Long,
            lowMemory: Boolean = false,
            candidateContexts: List<Int> = DEFAULT_CONTEXT_CANDIDATES,
            kvCacheType: KvCacheType = KvCacheType.FP16
        ): ContextFitSelection {
            val maxSupported = metadata.contextLength.takeIf { it > 0 } ?: DEFAULT_MIN_RUNTIME_CTX
            val candidates = candidateContexts
                .filter { it in 1..maxSupported }
                .distinct()
                .sortedDescending()
                .ifEmpty { listOf(maxSupported.coerceAtMost(512).coerceAtLeast(1)) }

            for (ctx in candidates) {
                val estimate = estimateRamFit(metadata, availableRamBytes, lowMemory, ctx, kvCacheType)
                if (estimate.fits) {
                    return ContextFitSelection(selectedCtx = ctx, estimate = estimate)
                }
            }

            val smallestCtx = candidates.last()
            val floorEstimate = estimateRamFit(metadata, availableRamBytes, lowMemory, smallestCtx, kvCacheType)
            return ContextFitSelection(selectedCtx = smallestCtx, estimate = floorEstimate)
        }

        private val FILENAME_QUANT_REGEX = Regex(
            "(?i)(Q[2-8]_[KM01](?:_[SML])?|IQ[1-4]_(?:XS|XXS|S|M|NL)|F16|F32|BF16)"
        )

        private fun resolveFileType(headerType: String, fileName: String): String {
            if (!headerType.startsWith("unknown")) return headerType
            return FILENAME_QUANT_REGEX.find(fileName)?.value?.uppercase() ?: "GGUF"
        }

        fun formatBytes(bytes: Long): String {
            val units = listOf("B", "KB", "MB", "GB", "TB")
            var size = bytes.coerceAtLeast(0L).toDouble()
            var unitIdx = 0
            while (size >= 1024.0 && unitIdx < units.size - 1) {
                size /= 1024.0
                unitIdx++
            }
            return "%.2f %s".format(size, units[unitIdx])
        }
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
     *   Rejection threshold: estimated > 85% of available RAM or lowMemory == true
     */
    fun estimateRamFitWithMetadata(metadata: ModelMetadata, memoryInfo: ActivityManager.MemoryInfo): RamFitEstimate =
        estimateRamFit(metadata, memoryInfo.availMem, memoryInfo.lowMemory)

    /** Fit estimate against the memory this device reports right now. */
    override fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate =
        selectContextAndEstimate(metadata).estimate

    override fun estimateRamFit(metadata: ModelMetadata, nCtx: Int): RamFitEstimate {
        val info = memoryInfo()
        return estimateRamFit(metadata, info.availMem, info.lowMemory, nCtx)
    }

    override fun selectContextAndEstimate(metadata: ModelMetadata): ContextFitSelection {
        val info = memoryInfo()
        return selectContextAndEstimate(metadata, info.availMem, info.lowMemory)
    }

    fun getAvailableRam(): Long = memoryInfo().availMem

    fun getTotalRam(): Long = memoryInfo().totalMem

    private fun memoryInfo(): ActivityManager.MemoryInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info
    }
}
