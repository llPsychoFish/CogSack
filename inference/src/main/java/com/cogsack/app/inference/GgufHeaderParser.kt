package com.cogsack.app.inference

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class GgufHeader(
    val version: Int = 0,
    val tensorCount: Long = 0,
    val kvCount: Long = 0,
    val metadata: Map<String, Any> = emptyMap()
) {
    private val architectureNameMap: Map<Any, String> = buildMap {
        0 to "llama"
        1 to "llama"
        2 to "llama"
        3 to "llama"
        4 to "llama"
        5 to "qwen2"
        6 to "qwen2vl"
        7 to "qwen3"
        8 to "qwen3moe"
        9 to "qwen3next"
        10 to "qwen"
        11 to "qwen2moe"
        12 to "qwen2vl"
        1.0f to "llama"
        2.0f to "gemma"
        3.0f to "gemma2"
        4.0f to "phi3"
        5.0f to "qwen2"
        6.0f to "mistral"
        7.0f to "mixtral"
        8.0f to "llama4"
        9.0f to "gpt2"
        10.0f to "falcon"
    }

    val architecture: String
        get() {
            val raw = metadata["general.architecture"]
            // Per GGUF specification, general.architecture is a STRING value
            if (raw is String) return raw
            // Fallback for non-standard metadata storage types
            if (raw is Long) return raw.toString()
            if (raw is Int) return raw.toString()
            if (raw is Short) return raw.toString()
            if (raw is Byte) return raw.toString()
            // Unknown type - fall back to key detection
            "unknown"
        }

    /** Detect architecture from metadata keys if general.architecture is unavailable or non-standard. */

    val modelName: String
        get() = metadata["general.name"] as? String ?: "unknown"

    val chatTemplate: String?
        get() = (metadata["tokenizer.chat_template"] as? String)?.takeIf { it.isNotBlank() }

    val fileType: String
        get() {
            val ft = metaLong("general.file_type")?.toInt() ?: -1
            val known = when (ft) {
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
                16 -> "Q4_K_S"
                17 -> "Q4_K_M"
                18 -> "Q4_K_L"
                19 -> "Q5_K_S"
                20 -> "Q5_K_M"
                21 -> "Q5_K_L"
                22 -> "Q6_K"
                else -> null
            }
            return known ?: detectQuantFromTensors(ft)
        }

    private fun detectQuantFromTensors(ft: Int): String {
        val tensorKeys = metadata.keys.filter { it.startsWith("tensor.") }
        for (key in tensorKeys) {
            val value = metadata[key]
            if (value is Map<*, *>) {
                val type = value["type"] as? Int ?: -1
                return when (type) {
                    0 -> "F32"
                    1 -> "F16"
                    2 -> "Q4_0"
                    3 -> "Q4_1"
                    4 -> "Q5_0"
                    5 -> "Q5_1"
                    6 -> "Q8_0"
                    7 -> "Q8_1"
                    8 -> "Q2_K"
                    9 -> "Q3_K"
                    10 -> "Q4_K"
                    11 -> "Q5_K"
                    12 -> "Q6_K"
                    else -> "unknown($ft)"
                }
            }
        }
        return "unknown($ft)"
    }

    val blockCount: Int
        get() {
            val archKey = "$architecture.block_count"
            val llamaKey = "llama.block_count"
            return metaInt(archKey, llamaKey) ?: 0
        }

    val contextLength: Int
        get() {
            val archKey = "$architecture.context_length"
            val llamaKey = "llama.context_length"
            return metaInt(archKey, llamaKey) ?: 2048
        }

    val headCount: Int
        get() {
            val archKey = "$architecture.attention.head_count"
            val llamaKey = "llama.attention.head_count"
            return metaInt(archKey, llamaKey) ?: 0
        }

    val headCountKv: Int
        get() {
            val archKey = "$architecture.attention.head_count_kv"
            val llamaKey = "llama.attention.head_count_kv"
            return metaInt(archKey, llamaKey) ?: 0
        }

    val embeddingLength: Int
        get() {
            val archKey = "$architecture.embedding_length"
            val llamaKey = "llama.embedding_length"
            return metaInt(archKey, llamaKey) ?: 0
        }
}

private const val MAX_HEADER_BYTES = 64L * 1024 * 1024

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

private fun readCount(input: FileInputStream, what: String): Int {
    val raw = ByteBuffer.wrap(readFullyNBytes(input, 8)).order(ByteOrder.LITTLE_ENDIAN).getLong()
    if (raw < 0 || raw > MAX_HEADER_BYTES) {
        throw IOException("invalid GGUF $what: $raw")
    }
    return raw.toInt()
}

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
            repeat(arrLen) { skipValue(fis, arrType) }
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

internal fun parseGgufHeader(file: File): GgufHeader {
    val fis = FileInputStream(file)
    var version = 0
    var tensorCount = 0L
    var kvCount = 0L
    val metadata = mutableMapOf<String, Any>()
    try {
        val magic = readFullyNBytes(fis, 4)
        if (magic.joinToString("") { "%02x".format(it) } != "47475546") {
            return GgufHeader()
        }

        val versionBytes = readFullyNBytes(fis, 4)
        version = ByteBuffer.wrap(versionBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()

        val tensorCountBytes = readFullyNBytes(fis, 8)
        tensorCount = ByteBuffer.wrap(tensorCountBytes).order(ByteOrder.LITTLE_ENDIAN).getLong()

        val kvCountBytes = readFullyNBytes(fis, 8)
        kvCount = ByteBuffer.wrap(kvCountBytes).order(ByteOrder.LITTLE_ENDIAN).getLong()

        for (i in 0 until kvCount) {
            val keyLen = readCount(fis, "key length")
            val keyBytes = readFullyNBytes(fis, keyLen)
            val key = String(keyBytes, charset("UTF-8"))

            val typeBytes = readFullyNBytes(fis, 4)
            val valueType = ByteBuffer.wrap(typeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()

            when (valueType) {
                0x00 -> {
                    val b = readFullyNBytes(fis, 1)
                    metadata[key] = b[0].toInt() and 0xFF
                }
                0x01 -> {
                    val b = readFullyNBytes(fis, 1)
                    metadata[key] = b[0].toByte().toInt()
                }
                0x02 -> {
                    val b = readFullyNBytes(fis, 2)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getShort().toInt() and 0xFFFF
                }
                0x03 -> {
                    val b = readFullyNBytes(fis, 2)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getShort().toInt()
                }
                0x04 -> {
                    val b = readFullyNBytes(fis, 4)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt().toLong() and 0xFFFFFFFFL
                }
                0x05 -> {
                    val b = readFullyNBytes(fis, 4)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt().toLong()
                }
                0x06 -> {
                    val b = readFullyNBytes(fis, 8)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong()
                }
                0x07 -> {
                    val b = readFullyNBytes(fis, 8)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong()
                }
                0x08 -> {
                    val b = readFullyNBytes(fis, 4)
                    metadata[key] = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getFloat()
                }
                0x09 -> {
                    val b = readFullyNBytes(fis, 1)
                    metadata[key] = b[0].toInt() != 0
                }
                0x0A -> {
                    val strLen = readCount(fis, "string length")
                    val strBytes = readFullyNBytes(fis, strLen)
                    metadata[key] = String(strBytes, charset("UTF-8"))
                }
                0x0B -> {
                    val arrTypeBytes = readFullyNBytes(fis, 4)
                    val arrType = ByteBuffer.wrap(arrTypeBytes).order(ByteOrder.LITTLE_ENDIAN).getInt()
                    val arrLen = readCount(fis, "array length")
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
        return GgufHeader(version, tensorCount, kvCount, metadata)
    } finally {
        fis.close()
    }
}
