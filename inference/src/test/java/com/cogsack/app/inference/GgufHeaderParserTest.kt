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
