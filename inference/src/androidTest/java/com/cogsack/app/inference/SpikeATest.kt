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
        
        if (!modelFile.exists()) {
            // Model not pushed yet - this is expected in CI or without device setup
            // The test will be run manually on device with model pushed
            return
        }
        
        val loaded = NativeBridge.loadModel(modelFile.absolutePath, 2048)
        assertTrue("Model should load successfully", loaded)
        
        val output = NativeBridge.generate("Hello", 32)
        assertNotNull("Generate should return non-null", output)
        // Note: output may be empty if model is not suitable, but should not crash
        
        NativeBridge.cancel()
        NativeBridge.unload()
        
        // Reload to verify no crashes
        val reloaded = NativeBridge.loadModel(modelFile.absolutePath, 2048)
        assertTrue("Model should reload successfully", reloaded)
        NativeBridge.unload()
    }
}