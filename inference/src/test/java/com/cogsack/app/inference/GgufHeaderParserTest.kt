package com.cogsack.app.inference

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GgufHeaderParserTest {

    @Test
    fun readsChatTemplateAndArchitectureFields() {
        val file = tempGguf(
            mapOf(
                "general.architecture" to "llama",
                "general.name" to "test-model",
                "general.file_type" to 18, // Q4_K_M
                "tokenizer.chat_template" to "<|im_start|>{{ message.role }}",
                "llama.block_count" to 16,
                "llama.context_length" to 4096,
                "llama.embedding_length" to 2048
            )
        )

        val header = parseGgufHeader(file)

        assertEquals("<|im_start|>{{ message.role }}", header.chatTemplate)
        assertEquals("llama", header.architecture)
        assertEquals("test-model", header.modelName)
        assertEquals("Q4_K_M", header.fileType)
        assertEquals(16, header.blockCount)
        assertEquals(4096, header.contextLength)
        assertEquals(2048, header.embeddingLength)
    }

    @Test
    fun chatTemplateIsNullWhenTheGgufHasNone() {
        val header = parseGgufHeader(tempGguf(mapOf("general.architecture" to "llama")))

        assertNull(header.chatTemplate)
    }

    @Test
    fun blankChatTemplateIsTreatedAsAbsent() {
        val header = parseGgufHeader(tempGguf(mapOf("tokenizer.chat_template" to "   ")))

        assertNull(header.chatTemplate)
    }

    @Test
    fun nonGgufFileReturnsDefaults() {
        val file = File.createTempFile("not-a-model", ".gguf")
        file.writeBytes(ByteArray(32) { 0x00 })
        file.deleteOnExit()

        val header = parseGgufHeader(file)

        assertEquals(0, header.version)
        assertEquals("unknown", header.architecture)
        assertNull(header.chatTemplate)
    }

    private fun tempGguf(metadata: Map<String, Any>): File {
        val file = File.createTempFile("gguf-header", ".gguf")
        file.writeBytes(buildHeader(metadata))
        file.deleteOnExit()
        return file
    }

    private fun buildHeader(metadata: Map<String, Any>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun le32(value: Int) =
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
        fun le64(value: Long) =
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array())

        out.write("GGUF".toByteArray())
        le32(3) // version
        le64(0L) // tensor count
        le64(metadata.size.toLong()) // kv count

        for ((key, value) in metadata) {
            val keyBytes = key.toByteArray(Charsets.UTF_8)
            le64(keyBytes.size.toLong())
            out.write(keyBytes)
            when (value) {
                is String -> {
                    le32(0x0A)
                    val strBytes = value.toByteArray(Charsets.UTF_8)
                    le64(strBytes.size.toLong())
                    out.write(strBytes)
                }
                is Int -> {
                    le32(0x04)
                    le32(value)
                }
                is Long -> {
                    le32(0x06)
                    le64(value)
                }
                else -> error("unsupported test metadata type: ${value::class}")
            }
        }
        return out.toByteArray()
    }
}

    @Test
    fun qwen2ArchitectureWithIntegerValue() {
        // Qwen2 stores general.architecture as FLOAT32 with value 5 (INT32 interpretation)
        val file = tempGguf(
            mapOf(
                "general.architecture" to 5,
                "general.name" to "qwen2-model",
                "general.file_type" to 18, // Q4_K_M
                "qwen2.block_count" to 24,
                "qwen2.context_length" to 8192,
                "qwen2.attention.head_count" to 40,
                "qwen2.attention.head_count_kv" to 8,
                "qwen2.embedding_length" to 5120
            )
        )

        val header = parseGgufHeader(file)

        // Should detect qwen2 from the integer value 5 mapping
        assertEquals("qwen2", header.architecture)
        assertEquals("qwen2-model", header.modelName)
        assertEquals("Q4_K_M", header.fileType)
        assertEquals(24, header.blockCount)
        assertEquals(8192, header.contextLength)
        assertEquals(40, header.headCount)
        assertEquals(8, header.headCountKv)
        assertEquals(5120, header.embeddingLength)
    }

    @Test
    fun qwen2ArchitectureWithStringValue() {
        // Qwen2 can also store architecture as string
        val file = tempGguf(
            mapOf(
                "general.architecture" to "qwen2",
                "general.name" to "qwen2-model",
                "general.file_type" to 18,
                "qwen2.block_count" to 24,
                "qwen2.context_length" to 8192,
                "qwen2.attention.head_count" to 40
            )
        )

        val header = parseGgufHeader(file)

        assertEquals("qwen2", header.architecture)
        assertEquals(24, header.blockCount)
        assertEquals(8192, header.contextLength)
        assertEquals(40, header.headCount)
    }

    @Test
    fun llamaArchitectureWithIntegerValue() {
        // Llama stores general.architecture as integer 0
        val file = tempGguf(
            mapOf(
                "general.architecture" to 0,
                "general.name" to "llama-model",
                "llama.block_count" to 32,
                "llama.context_length" to 4096,
                "llama.attention.head_count" to 32
            )
        )

        val header = parseGgufHeader(file)

        assertEquals("llama", header.architecture)
        assertEquals(32, header.blockCount)
        assertEquals(4096, header.contextLength)
        assertEquals(32, header.headCount)
    }

    @Test
    fun architectureDetectionFromKeysFallback() {
        // Test fallback when general.architecture is missing
        val file = tempGguf(
            mapOf(
                "qwen2.block_count" to 16,
                "qwen2.context_length" to 2048,
                "qwen2.attention.head_count" to 12
            )
        )

        val header = parseGgufHeader(file)

        // Should detect qwen2 from keys even without general.architecture
        assertEquals("qwen2", header.architecture)
        assertEquals(16, header.blockCount)
        assertEquals(2048, header.contextLength)
        assertEquals(12, header.headCount)
    }

    @Test
    fun unknownArchitectureFallsBackToUnknown() {
        // Test with no recognizable architecture
        val file = tempGguf(
            mapOf(
                "general.name" to "unknown-model"
            )
        )

        val header = parseGgufHeader(file)

        assertEquals("unknown", header.architecture)
    }
