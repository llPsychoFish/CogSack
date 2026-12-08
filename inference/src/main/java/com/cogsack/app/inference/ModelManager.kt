package com.cogsack.app.inference

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.IOException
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

    private companion object {
        /** Sanity cap for any single length/count read from a GGUF header. */
        const val MAX_HEADER_BYTES = 64L * 1024 * 1024
    }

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

    /** Read a GGUF count/length field and reject values that cannot fit in the file. */
    private fun readCount(input: FileInputStream, what: String): Int {
        val raw = ByteBuffer.wrap(readFullyNBytes(input, 8)).order(ByteOrder.LITTLE_ENDIAN).getLong()
        if (raw < 0 || raw > MAX_HEADER_BYTES) {
            throw IOException("invalid GGUF $what: $raw")
        }
        return raw.toInt()
    }

    /** Skip one metadata value of [type] without materialising it. */
    private fun skipValue(input: FileInputStream, type: Int) {
        when (type) {
            0x00, 0x01, 0x09 -> skipFully(input, 1)
            0x02, 0x03 -> skipFully(input, 2)
            0x04, 0x05, 0x08 -> skipFully(input, 4)
            0x06, 0x07 -> skipFully(input, 8)
            0x0A -> skipFully(input, readCount(input, "string length").toLong())
            0x0B -> {
                val arrType = ByteBuffer.wrap(readFullyNBytes(input, 4))
                    .order(ByteOrder.LITTLE_ENDIAN).getInt()
                val arrLen = readCount(input, "array length")
                repeat(arrLen) { skipValue(input, arrType) }
            }
            else -> throw IOException("unknown GGUF metadata type $type")
        }
    }

    private fun skipFully(input: FileInputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else if (input.read() < 0) {
                throw java.io.EOFException("unexpected end of GGUF header")
            } else {
                remaining--
            }
        }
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
        var version = 0
        var tensorCount = 0L
        var kvCount = 0L
        val metadata = mutableMapOf<String, Any>()
        try {
            val magic = readFullyNBytes(fis,4)
            if (magic.joinToString("") { "%02x".format(it) } != "47475546") {
                // Not a GGUF file — return defaults
                return GgufHeader()
            }

            val versionBytes = readFullyNBytes(fis,4)
            version = ByteBuffer.wrap(versionBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()

            // Tensor count and KV count (v3) or just tensor count (v2)
            val tensorCountBytes = readFullyNBytes(fis,8)
            tensorCount = ByteBuffer.wrap(tensorCountBytes).order(ByteOrder.LITTLE_ENDIAN).getLong()

            val kvCountBytes = readFullyNBytes(fis,8)
            kvCount = ByteBuffer.wrap(kvCountBytes).order(ByteOrder.LITTLE_ENDIAN).getLong()

            for (i in 0 until kvCount) {
                // key length (8 bytes LE), bounded by the file size
                val keyLen = readCount(fis, "key length")

                // key (UTF-8)
                val keyBytes = readFullyNBytes(fis,keyLen)
                val key = String(keyBytes, charset("UTF-8"))

                // value type (4 bytes LE)
                val typeBytes = readFullyNBytes(fis,4)
                val valueType = ByteBuffer.wrap(typeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()

                when (valueType) {
                    0x00 -> { // UINT8
                        val b = readFullyNBytes(fis,1)
                        metadata[key] = b[0].toInt() and 0xFF
                    }
                    0x01 -> { // INT8
                        val b = readFullyNBytes(fis,1)
                        metadata[key] = b[0].toByte().toInt()
                    }
                    0x02 -> { // UINT16
                        val b = readFullyNBytes(fis,2)
                        metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getShort().toInt() and 0xFFFF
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
                        val strLen = readCount(fis, "string length")
                        val strBytes = readFullyNBytes(fis,strLen)
                        metadata[key] = String(strBytes, charset("UTF-8"))
                    }
                    0x0B -> { // ARRAY
                        val arrTypeBytes = readFullyNBytes(fis,4)
                        val arrType = ByteBuffer.wrap(arrTypeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()
                        val arrLen = readCount(fis, "array length")
                        // Elements may be variable-width (strings, nested arrays),
                        // so walk them instead of multiplying by a fixed size.
                        repeat(arrLen) { skipValue(fis, arrType) }
                    }
                    else -> throw IOException("unknown GGUF metadata type $valueType for key '$key'")
                }
            }

            return GgufHeader(
                version = version,
                tensorCount = tensorCount,
                kvCount = kvCount,
                metadata = metadata
            )
        } catch (e: Exception) {
            // Malformed/truncated header: keep whatever metadata was parsed
            // instead of discarding an otherwise usable prefix.
            return GgufHeader(version, tensorCount, kvCount, metadata)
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
                val ft = metaLong("general.file_type")?.toInt() ?: -1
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
            get() = metaInt("$architecture.block_count", "llama.block_count") ?: 0

        val contextLength: Int
            get() = metaInt("$architecture.context_length", "llama.context_length") ?: 2048

        val headCount: Int
            get() = metaInt("$architecture.attention.head_count", "llama.attention.head_count") ?: 0

        val headCountKv: Int
            get() = metaInt("$architecture.attention.head_count_kv", "llama.attention.head_count_kv") ?: 0

        val embeddingLength: Int
            get() = metaInt("$architecture.embedding_length", "llama.embedding_length") ?: 0

        /** GGUF stores UINT32/UINT64 as Long; accept every numeric shape. */
        private fun metaLong(key: String): Long? = when (val value = metadata[key]) {
            is Int -> value.toLong()
            is Long -> value
            is Short -> value.toLong()
            is Byte -> value.toLong()
            else -> null
        }

        private fun metaInt(vararg keys: String): Int? = keys.firstNotNullOfOrNull { key ->
            metaLong(key)?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
        }
    }
}