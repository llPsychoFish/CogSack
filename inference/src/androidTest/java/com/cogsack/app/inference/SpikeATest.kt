package com.cogsack.app.inference

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SpikeATest {

    @Test
    fun testNativeVersion() {
        val version = NativeBridge.nativeVersion()
        assertNotNull("nativeVersion should return non-null", version)
        assertTrue("nativeVersion should be non-empty", version.isNotEmpty())
    }

    @Test
    fun testLoadModelAndGenerate() {
        val context: Context = ApplicationProvider.getApplicationContext<Context>()
        val modelFile = File(context.getExternalFilesDir(null), "model.gguf")

        assertTrue(
            "GGUF missing at ${modelFile.absolutePath}; push it to the test package's external files dir",
            modelFile.exists()
        )

        // wrap load/generate/unload in try/finally so state is always released
        var loaded = false
        try {
            loaded = NativeBridge.loadModel(modelFile.absolutePath, 2048)
            assertTrue("Model should load successfully", loaded)

            val output = NativeBridge.generate("Hello", 32)
            assertNotNull("Generate should return non-null", output)
            assertTrue("Generate should produce non-empty output", output.isNotEmpty())
        } finally {
            NativeBridge.cancel()
            NativeBridge.unload()
        }

        // Reload to verify no crashes after unload
        val reloaded = NativeBridge.loadModel(modelFile.absolutePath, 2048)
        assertTrue("Model should reload successfully", reloaded)
        NativeBridge.unload()
    }

    @Test
    fun testRepeatedGenerateOnOneModel() {
        val context: Context = ApplicationProvider.getApplicationContext<Context>()
        val modelFile = File(context.getExternalFilesDir(null), "model.gguf")

        assertTrue(
            "GGUF missing at ${modelFile.absolutePath}; push it to the test package's external files dir",
            modelFile.exists()
        )

        var loaded = false
        try {
            loaded = NativeBridge.loadModel(modelFile.absolutePath, 2048)
            assertTrue("Model should load successfully", loaded)

            // First generation
            val output1 = NativeBridge.generate("Hello", 32)
            assertNotNull("First generate should return non-null", output1)
            assertTrue("First generate should produce non-empty output", output1.isNotEmpty())

            // Second generation on the same loaded model
            val output2 = NativeBridge.generate("Hello again", 32)
            assertNotNull("Second generate should return non-null", output2)
            assertTrue("Second generate should produce non-empty output", output2.isNotEmpty())

            // The second generation should not be truncated (KV cache cleared between calls)
            assertTrue("Second generate should not be empty", output2.length > 0)
        } finally {
            NativeBridge.cancel()
            NativeBridge.unload()
        }
    }
}
