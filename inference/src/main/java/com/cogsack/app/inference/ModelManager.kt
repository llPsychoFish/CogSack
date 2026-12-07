package com.cogsack.app.inference

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream

data class ModelMetadata(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val nCtx: Int = 2048,
    val quantization: String = "unknown"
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
            ModelMetadata(
                path = file.absolutePath,
                name = file.nameWithoutExtension,
                sizeBytes = file.length()
            )
        } ?: emptyList()
    }

    fun importModel(uri: Uri): ModelMetadata? {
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
            ModelMetadata(
                path = destFile.absolutePath,
                name = destFile.nameWithoutExtension,
                sizeBytes = destFile.length()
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

    fun getAvailableRam(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.maxMemory()
    }
}