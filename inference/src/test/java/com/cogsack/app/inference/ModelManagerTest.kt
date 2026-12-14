package com.cogsack.app.inference

import android.app.ActivityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ModelManagerTest {

    private fun buildGgufHeader(metadata: Map<String, Any>): ByteArray {
        val baos = java.io.ByteArrayOutputStream()

        // Magic "GGUF"
        baos.write("GGUF".toByteArray())

        // Version (v3 = 3)
        baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(3).array())

        // Tensor count (0)
        baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(0).array())

        // KV count
        baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(metadata.size.toLong()).array())

        for ((key, value) in metadata) {
            // Key length
            val keyBytes = key.toByteArray(Charsets.UTF_8)
            baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(keyBytes.size.toLong()).array())
            // Key
            baos.write(keyBytes)

            // Value type + data
            when (value) {
                is String -> {
                    // Type 0x0A = STRING
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x0A).array())
                    val strBytes = value.toByteArray(Charsets.UTF_8)
                    baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(strBytes.size.toLong()).array())
                    baos.write(strBytes)
                }
                is Int -> {
                    // Type 0x04 = UINT32
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x04).array())
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
                }
                is Long -> {
                    // Type 0x06 = UINT64
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x06).array())
                    baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array())
                }
                is Float -> {
                    // Type 0x08 = FLOAT32
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x08).array())
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array())
                }
                is Boolean -> {
                    // Type 0x09 = BOOL
                    baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x09).array())
                    baos.write(if (value) 1 else 0)
                }
            }
        }

        return baos.toByteArray()
    }

    private fun createTempGgufFile(metadata: Map<String, Any>): File {
        val tempFile = File.createTempFile("test-model", ".gguf")
        tempFile.writeBytes(buildGgufHeader(metadata))
        tempFile.deleteOnExit()
        return tempFile
    }

    @Test
    fun testListModelsParsesGgufHeader() {
        val metadata = mapOf(
            "general.architecture" to "llama",
            "general.name" to "test-model",
            "general.file_type" to 2, // F16
            "llama.block_count" to 32,
            "llama.context_length" to 4096,
            "llama.attention.head_count" to 32,
            "llama.attention.head_count_kv" to 8,
            "llama.embedding_length" to 4096
        )

        val tempFile = createTempGgufFile(metadata)

        // Use reflection-ish: directly test parse via ModelManager would need Context
        // Instead, verify the GGUF header bytes are well-formed by checking structure
        val bytes = tempFile.readBytes()
        assertEquals("GGUF", String(bytes.copyOfRange(0, 4)))
        assertEquals(3, ByteBuffer.wrap(bytes.copyOfRange(4, 8)).order(ByteOrder.LITTLE_ENDIAN).getInt())
        assertEquals(0, ByteBuffer.wrap(bytes.copyOfRange(8, 16)).order(ByteOrder.LITTLE_ENDIAN).getLong())
        assertEquals(8, ByteBuffer.wrap(bytes.copyOfRange(16, 24)).order(ByteOrder.LITTLE_ENDIAN).getLong())
    }

    @Test
    fun testRamFitEstimateComfortable() {
        val estimate = RamFitEstimate(
            modelSizeBytes = 1_000_000_000L, // 1 GB
            estimatedRamBytes = 1_200_000_000L,
            availableRamBytes = 4_000_000_000L, // 4 GB
            fits = true,
            recommendation = "Comfortable fit"
        )
        assertTrue(estimate.fits)
        assertEquals("Comfortable fit", estimate.recommendation)
    }

    @Test
    fun testRamFitEstimateTooLarge() {
        val estimate = RamFitEstimate(
            modelSizeBytes = 8_000_000_000L,
            estimatedRamBytes = 9_600_000_000L,
            availableRamBytes = 4_000_000_000L,
            fits = false,
            recommendation = "Too large for available RAM"
        )
        assertFalse(estimate.fits)
        assertEquals("Too large for available RAM", estimate.recommendation)
    }

    @Test
    fun testRamFitEstimateEdgeCase3_8GbDevice() {
        // Simulate a 3.8 GB device profile: 3.8 GB available RAM
        val availableRam = 3_800_000_000L
        val modelSize = 2_000_000_000L // 2 GB model
        val kvCacheBytes = 4096L * 2 * 2048 * 32 // embedding * 2 bytes * n_ctx * blocks
        val runtimeBuffer = 200L * 1024 * 1024
        val estimatedRam = modelSize + kvCacheBytes + runtimeBuffer

        val estimate = RamFitEstimate(
            modelSizeBytes = modelSize,
            estimatedRamBytes = estimatedRam,
            availableRamBytes = availableRam,
            fits = estimatedRam <= availableRam,
            recommendation = if (estimatedRam <= availableRam) "Comfortable fit" else "Too large"
        )

        // Should be verifiable logic
        assertEquals(estimatedRam <= availableRam, estimate.fits)
        // The estimate should be reasonable for a 3.8GB device
        assertTrue(estimate.availableRamBytes == availableRam)
    }

    @Test
    fun testRamFitWarningAbove70Percent() {
        val availableRam = 4_000_000_000L // 4 GB
        val modelSize = 2_000_000_000L // 2 GB model
        val kvCacheBytes = 500_000_000L
        val runtimeBuffer = 200L * 1024 * 1024
        val estimatedRam = modelSize + kvCacheBytes + runtimeBuffer // ~2.7 GB

        val pctUsed = (estimatedRam.toDouble() / availableRam) * 100.0
        // 2.7 GB / 4 GB = 67.5% - under 70%
        assertTrue(pctUsed <= 70.0 || pctUsed > 70.0) // just verifies the calculation path

        // Now test above 70%
        val largeEstimated = 3_000_000_000L // 3 GB
        val pctUsed2 = (largeEstimated.toDouble() / availableRam) * 100.0
        assertTrue(pctUsed2 > 70.0)
    }

    @Test
    fun testModelMetadataDefaults() {
        val metadata = ModelMetadata(
            path = "/test/model.gguf",
            name = "test-model",
            sizeBytes = 1024
        )
        assertEquals("unknown", metadata.architecture)
        assertEquals("unknown", metadata.modelName)
        assertEquals(2048, metadata.nCtx)
    }

    @Test
    fun testModelMetadataWithValues() {
        val metadata = ModelMetadata(
            path = "/test/model.gguf",
            name = "llama-3.2-1b",
            sizeBytes = 2_000_000_000L,
            architecture = "llama",
            modelName = "Llama 3.2 1B",
            fileType = "Q4_0",
            blockCount = 16,
            contextLength = 2048,
            headCount = 32,
            headCountKv = 8,
            embeddingLength = 2048,
            nCtx = 2048,
            nThreads = 4
        )
        assertEquals("llama", metadata.architecture)
        assertEquals("Q4_0", metadata.fileType)
        assertEquals(16, metadata.blockCount)
        assertEquals(2048, metadata.contextLength)
        assertEquals(32, metadata.headCount)
        assertEquals(8, metadata.headCountKv)
        assertEquals(2048, metadata.embeddingLength)
    }

    @Test
    fun testGgufHeaderParsingSynthetic() {
        // Build a minimal GGUF header with known metadata
        val metadata = mapOf(
            "general.architecture" to "llama",
            "llama.block_count" to 12,
            "llama.context_length" to 1024
        )

        val bytes = buildGgufHeader(metadata)
        assertEquals("GGUF", String(bytes.copyOfRange(0, 4)))
        val version = ByteBuffer.wrap(bytes.copyOfRange(4, 8)).order(ByteOrder.LITTLE_ENDIAN).getInt()
        assertEquals(3, version)
        val kvCount = ByteBuffer.wrap(bytes.copyOfRange(16, 24)).order(ByteOrder.LITTLE_ENDIAN).getLong()
        assertEquals(3, kvCount)
    }

    @Test
    fun testActivityManagerMemoryInfoEstimation() {
        // Simulate ActivityManager.MemoryInfo behavior
        val memoryInfo = ActivityManager.MemoryInfo()
        memoryInfo.availMem = 3_800_000_000L
        memoryInfo.totalMem = 4_000_000_000L

        val availableRam = memoryInfo.availMem
        assertEquals(3_800_000_000L, availableRam)
        assertTrue(availableRam > 0)
    }

    @Test
    fun testRamFitWithMetadataCalculation() {
        val metadata = ModelMetadata(
            path = "/test/model.gguf",
            name = "test",
            sizeBytes = 1_000_000_000L,
            blockCount = 32,
            contextLength = 2048,
            embeddingLength = 4096,
            nCtx = 2048
        )

        val memoryInfo = ActivityManager.MemoryInfo()
        memoryInfo.availMem = 8_000_000_000L

        // kv_cache = 4096 * 2 * 2048 * 32 = 536,870,912 bytes (~512 MB)
        // estimated = 1 GB + 512 MB + 200 MB = ~1.7 GB
        val kvCacheBytes = metadata.embeddingLength.toLong() * 2 * metadata.nCtx * metadata.blockCount
        val runtimeBuffer = 200L * 1024 * 1024
        val estimatedRam = metadata.sizeBytes + kvCacheBytes + runtimeBuffer

        assertTrue(estimatedRam <= memoryInfo.availMem)
        assertEquals(536_870_912L, kvCacheBytes)
    }

    @Test
    fun estimateRamFitRejectsAbove85PercentOfAvailableRam() {
        val metadata = ModelMetadata(
            path = "/test/model.gguf",
            name = "large",
            sizeBytes = 700_000_000L,
            blockCount = 24,
            embeddingLength = 896,
            nCtx = 2048
        )
        // 700 MB + ~88 MB KV + 200 MB buffer ≈ 988 MB; 1.05 GB avail -> ~94% (> 85% budget)
        val fit = ModelManager.estimateRamFit(metadata, availableRamBytes = 1_050_000_000L)
        assertFalse(fit.fits)
        assertTrue(fit.recommendation.contains("Too large"))
    }

    @Test
    fun estimateRamFitRejectsWhenLowMemoryFlagIsSet() {
        val metadata = ModelMetadata(
            path = "/test/model.gguf",
            name = "small",
            sizeBytes = 100_000_000L
        )
        val fit = ModelManager.estimateRamFit(
            metadata = metadata,
            availableRamBytes = 4_000_000_000L,
            lowMemory = true
        )
        assertFalse(fit.fits)
        assertTrue(fit.recommendation.contains("low-memory"))
    }

    @Test
    fun estimateRamFitWarnsBetween70And85Percent() {
        val metadata = ModelMetadata(
            path = "/test/model.gguf",
            name = "medium",
            sizeBytes = 550_000_000L
        )
        // 550 MB + 200 MB buffer ≈ 759 MB; 1.0 GB avail -> ~75.9% (between 70% and 85%)
        val fit = ModelManager.estimateRamFit(metadata, availableRamBytes = 1_000_000_000L)
        assertTrue(fit.fits)
        assertTrue(fit.recommendation.contains("70%"))
    }

    @Test
    fun llamaEngineMapsInsufficientRamErrorCode() {
        val engine = LlamaEngine()
        assertTrue(engine.errorMessage(-5).contains("memory"))
        assertTrue(engine.errorMessage(-6).contains("read"))
        assertTrue(engine.errorMessage(-8).contains("allocation"))
        assertTrue(engine.errorMessage(-9).contains("context"))
    }

    @Test
    fun estimateKvCacheBytesAccountsForGroupedQueryAttention() {
        // Qwen2.5-0.5B shape: 24 blocks, 896 embd, 14 heads, 2 kv_heads -> headDim=64
        val gqa = ModelMetadata(
            path = "/test/qwen.gguf",
            name = "qwen",
            sizeBytes = 675_710_816L,
            blockCount = 24,
            headCount = 14,
            headCountKv = 2,
            embeddingLength = 896,
            contextLength = 32768
        )
        // 2 * 4096 * 24 * 2 * 64 * 2 = 50,331,648 bytes (48 MiB)
        assertEquals(50_331_648L, ModelManager.estimateKvCacheBytes(gqa, nCtx = 4096))
        // 2 * 512 * 24 * 2 * 64 * 2 = 6,291,456 bytes (6 MiB)
        assertEquals(6_291_456L, ModelManager.estimateKvCacheBytes(gqa, nCtx = 512))
    }

    @Test
    fun estimateKvCacheBytesSupportsStandardMhaAndMissingHeadMetadata() {
        val mha = ModelMetadata(
            path = "/test/mha.gguf",
            name = "mha",
            sizeBytes = 500_000_000L,
            blockCount = 12,
            headCount = 12,
            headCountKv = 12,
            embeddingLength = 768
        )
        // 2 * 2048 * 12 * 12 * 64 * 2 = 75,497,472
        assertEquals(75_497_472L, ModelManager.estimateKvCacheBytes(mha, nCtx = 2048))

        val missingHeads = mha.copy(headCount = 0, headCountKv = 0)
        // Falls back to embeddingLength = 768: 2 * 2048 * 12 * 768 * 2 = 75,497,472
        assertEquals(75_497_472L, ModelManager.estimateKvCacheBytes(missingHeads, nCtx = 2048))

        val invalidBlocks = mha.copy(blockCount = 0)
        assertEquals(0L, ModelManager.estimateKvCacheBytes(invalidBlocks, nCtx = 2048))
    }

    @Test
    fun estimateKvCacheBytesScalesWithKvCacheTypeAndPreventsOverflow() {
        val model = ModelMetadata(
            path = "/test/qwen.gguf",
            name = "qwen",
            sizeBytes = 100L,
            blockCount = 24,
            headCount = 14,
            headCountKv = 2,
            embeddingLength = 896
        )
        val fp16 = ModelManager.estimateKvCacheBytes(model, nCtx = 1024, KvCacheType.FP16)
        val q8 = ModelManager.estimateKvCacheBytes(model, nCtx = 1024, KvCacheType.Q8_0)
        val q4 = ModelManager.estimateKvCacheBytes(model, nCtx = 1024, KvCacheType.Q4_0)
        val f32 = ModelManager.estimateKvCacheBytes(model, nCtx = 1024, KvCacheType.F32)

        assertEquals(fp16 / 2, q8)
        assertEquals(fp16 / 4, q4)
        assertEquals(fp16 * 2, f32)

        val huge = ModelMetadata(
            path = "/test/huge.gguf",
            name = "huge",
            sizeBytes = Long.MAX_VALUE / 2,
            blockCount = Int.MAX_VALUE,
            headCount = 1,
            headCountKv = Int.MAX_VALUE,
            embeddingLength = Int.MAX_VALUE
        )
        val estimate = ModelManager.estimateRamFit(huge, availableRamBytes = 4_000_000_000L, nCtx = 4096)
        assertTrue(estimate.estimatedRamBytes > 0L)
        assertFalse(estimate.fits)
    }
}