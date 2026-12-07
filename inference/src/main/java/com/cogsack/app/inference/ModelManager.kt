package com.cogsack.app.inference

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    val nThreads: Int = 4
)

data class RamFitEstimate(
    val modelSizeBytes: Long,
    val estimatedRamBytes: Long,
    val availableRamBytes: Long,
    val fits: Boolean,
    val recommendation: String
)

class ModelManager(private val context: Context) {

    private val modelsDir: File = File(context.filesDir, "models")

    init {
        modelsDir.mkdirs()
    }

    fun listModels(): List<ModelMetadata> {
        return modelsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".gguf", ignoreCase = true)
        }?.map { file ->
            val metadata = parseGgufHeader(file)
            ModelMetadata(
                path = file.absolutePath,
                name = file.nameWithoutExtension,
                sizeBytes = file.length(),
                architecture = metadata.architecture,
                modelName = metadata.modelName,
                fileType = metadata.fileType,
                blockCount = metadata.blockCount,
                contextLength = metadata.contextLength,
                headCount = metadata.headCount,
                headCountKv = metadata.headCountKv,
                embeddingLength = metadata.embeddingLength,
                nCtx = metadata.contextLength.coerceAtLeast(2048),
                nThreads = Runtime.getRuntime().availableProcessors()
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
            val metadata = parseGgufHeader(destFile)
            ModelMetadata(
                path = destFile.absolutePath,
                name = destFile.nameWithoutExtension,
                sizeBytes = destFile.length(),
                architecture = metadata.architecture,
                modelName = metadata.modelName,
                fileType = metadata.fileType,
                blockCount = metadata.blockCount,
                contextLength = metadata.contextLength,
                headCount = metadata.headCount,
                headCountKv = metadata.headCountKv,
                embeddingLength = metadata.embeddingLength,
                nCtx = metadata.contextLength.coerceAtLeast(2048),
                nThreads = Runtime.getRuntime().availableProcessors()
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

    fun getAvailableRam(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem
    }

    fun getTotalRam(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem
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

    /** Read exactly n bytes compatibly with minSdk 26 (readNBytes is API 33+). */
    private fun readFullyNBytes(input: FileInputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var offset = 0
        while (offset < n) {
            val read = input.read(buf, offset, n - offset)
            if (read < 0) throw java.io.EOFException("unexpected end of stream")
            offset += read
        }
        return buf
    }

    /**
     * Pure-Kotlin GGUF v2/v3 header parser. Reads metadata key-values without loading
     * tensor weights. Supports:
     *   - general.architecture
     *   - general.name
     *   - general.file_type
     *   - <arch>.block_count
     *   - <arch>.context_length
     *   - <arch>.attention.head_count
     *   - <arch>.attention.head_count_kv
     *   - <arch>.embedding_length
     */
    private fun parseGgufHeader(file: File): GgufHeader {
        val fis = FileInputStream(file)
        try {
            val magic = readFullyNBytes(fis,4)
            if (magic.joinToString("") { "%02x".format(it) } != "47475546") {
                // Not a GGUF file — return defaults
                return GgufHeader()
            }

            val versionBytes = readFullyNBytes(fis,4)
            val version = ByteBuffer.wrap(versionBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()

            // Tensor count and KV count (v3) or just tensor count (v2)
            val tensorCountBytes = readFullyNBytes(fis,8)
            val tensorCount = ByteBuffer.wrap(tensorCountBytes).order(ByteOrder.LITTLE_ENDIAN).getLong()

            val kvCountBytes = readFullyNBytes(fis,8)
            val kvCount = ByteBuffer.wrap(kvCountBytes).order(ByteOrder.LITTLE_ENDIAN).getLong()

            val metadata = mutableMapOf<String, Any>()

            for (i in 0 until kvCount) {
                // key length (8 bytes LE)
                val keyLenBytes = readFullyNBytes(fis,8)
                val keyLen = ByteBuffer.wrap(keyLenBytes).order(ByteOrder.LITTLE_ENDIAN).getLong().toInt()

                // key (UTF-8)
                val keyBytes = readFullyNBytes(fis,keyLen)
                val key = String(keyBytes, charset("UTF-8"))

                // value type (4 bytes LE)
                val typeBytes = readFullyNBytes(fis,4)
                val valueType = ByteBuffer.wrap(typeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()

                when (valueType) {
                    0x00 -> { // UINT8
                        val b = readFullyNBytes(fis,1)
                        metadata[key] = b[0].toInt()
                    }
                    0x01 -> { // INT8
                        val b = readFullyNBytes(fis,1)
                        metadata[key] = b[0].toByte().toInt()
                    }
                    0x02 -> { // UINT16
                        val b = readFullyNBytes(fis,2)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getShort().toInt()
                    }
                    0x03 -> { // INT16
                        val b = readFullyNBytes(fis,2)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getShort().toInt()
                    }
                    0x04 -> { // UINT32
                        val b = readFullyNBytes(fis,4)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt().toLong() and 0xFFFFFFFFL
                    }
                    0x05 -> { // INT32
                        val b = readFullyNBytes(fis,4)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt().toLong()
                    }
                    0x06 -> { // UINT64
                        val b = readFullyNBytes(fis,8)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong()
                    }
                    0x07 -> { // INT64
                        val b = readFullyNBytes(fis,8)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong()
                    }
                    0x08 -> { // FLOAT32
                        val b = readFullyNBytes(fis,4)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getFloat()
                    }
                    0x09 -> { // BOOL
                        val b = readFullyNBytes(fis,1)
                        metadata[key] = b[0].toInt() != 0
                    }
                    0x0A -> { // STRING
                        val strLenBytes = readFullyNBytes(fis,8)
                        val strLen = ByteBuffer.wrap(strLenBytes).order(ByteOrder.LITTLE_ENDIAN).getLong().toInt()
                        val strBytes = readFullyNBytes(fis,strLen)
                        metadata[key] = String(strBytes, charset("UTF-8"))
                    }
                    0x0B -> { // ARRAY
                        val arrTypeBytes = readFullyNBytes(fis,4)
                        val arrType = ByteBuffer.wrap(arrTypeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()
                        val arrLenBytes = readFullyNBytes(fis,8)
                        val arrLen = ByteBuffer.wrap(arrLenBytes).order(ByteOrder.LITTLE_ENDIAN).getLong().toInt()
                        // Skip array elements
                        val elemSize = when (arrType) {
                            0x00 -> 1
                            0x01 -> 1
                            0x02, 0x03 -> 2
                            0x04, 0x05, 0x08 -> 4
                            0x06, 0x07 -> 8
                            else -> 1
                        }
                        fis.skip(arrLen.toLong() * elemSize)
                    }
                    0x0C -> { // KEY_VALUE (type 0x0C is reserved/unknown, skip)
                        // Skip unknown type
                    }
                    else -> {
                        // Unknown type — try to skip 8 bytes
                        fis.skip(8)
                    }
                }
            }

            return GgufHeader(
                version = version,
                tensorCount = tensorCount,
                kvCount = kvCount,
                metadata = metadata
            )
        } catch (e: Exception) {
            return GgufHeader()
        } finally {
            fis.close()
        }
    }

    private data class GgufHeader(
        val version: Int = 0,
        val tensorCount: Long = 0,
        val kvCount: Long = 0,
        val metadata: Map<String, Any> = emptyMap()
    ) {
        val architecture: String
            get() = metadata["general.architecture"] as? String ?: "unknown"

        val modelName: String
            get() = metadata["general.name"] as? String ?: "unknown"

        val fileType: String
            get() {
                val ft = metadata["general.file_type"] as? Int ?: -1
                return when (ft) {
                    1 -> "F32"
                    2 -> "F16"
                    5 -> "Q4_0"
                    6 -> "Q4_1"
                    7 -> "Q5_0"
                    8 -> "Q5_1"
                    9 -> "Q8_0"
                    10 -> "Q8_1"
                    12 -> "Q2_K"
                    13 -> "Q3_K_S"
                    14 -> "Q3_K_M"
                    15 -> "Q3_K_L"
                    16 -> "Q3_K_XL"
                    17 -> "Q4_K_S"
                    18 -> "Q4_K_M"
                    19 -> "Q4_K_L"
                    20 -> "Q5_K_S"
                    21 -> "Q5_K_M"
                    22 -> "Q5_K_L"
                    23 -> "Q6_K"
                    else -> "unknown($ft)"
                }
            }

        val blockCount: Int
            get() = metadata["${architecture}.block_count"] as? Int
                ?: metadata["llama.block_count"] as? Int
                ?: 0

        val contextLength: Int
            get() = metadata["${architecture}.context_length"] as? Int
                ?: metadata["llama.context_length"] as? Int
                ?: 2048

        val headCount: Int
            get() = metadata["${architecture}.attention.head_count"] as? Int
                ?: metadata["llama.attention.head_count"] as? Int
                ?: 0

        val headCountKv: Int
            get() = metadata["${architecture}.attention.head_count_kv"] as? Int
                ?: metadata["llama.attention.head_count_kv"] as? Int
                ?: 0

        val embeddingLength: Int
            get() = metadata["${architecture}.embedding_length"] as? Int
                ?: metadata["llama.embedding_length"] as? Int
                ?: 0
    }
}