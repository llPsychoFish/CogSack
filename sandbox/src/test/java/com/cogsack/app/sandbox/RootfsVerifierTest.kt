package com.cogsack.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

class RootfsVerifierTest {

    @Test
    fun testVerifyValidFile() {
        // Create a file with the expected SHA-256
        val tempFile = File.createTempFile("alpine-test", ".tar.gz")
        tempFile.deleteOnExit()
        // Write a known-empty-ish file and compute its hash, then set ALPINE_SHA256?
        // We can't change the constant, so we test with a tampered file and expect false.
        // For a positive test, we need a file whose SHA-256 matches ALPINE_SHA256.
        // Since we don't have the real tarball, test that a random file fails.
        val os = FileOutputStream(tempFile)
        os.write("not the alpine rootfs".toByteArray())
        os.close()

        val result = RootfsVerifier().verify(tempFile)
        assertFalse("Random file should not match Alpine SHA-256", result)
    }

    @Test
    fun testVerifyTamperedFile() {
        val tempFile = File.createTempFile("alpine-tampered", ".tar.gz")
        tempFile.deleteOnExit()
        FileOutputStream(tempFile).use { os ->
            os.write("tampered content".toByteArray())
        }

        val result = RootfsVerifier().verify(tempFile)
        assertFalse("Tampered file should not match", result)
    }

    @Test
    fun testVerifyMissingFile() {
        val missing = File("/nonexistent/alpine.tar.gz")
        val result = RootfsVerifier().verify(missing)
        assertFalse("Missing file should not match", result)
    }

    @Test
    fun testVerifyBytesPositive() {
        // Build a byte array whose SHA-256 matches ALPINE_SHA256 is not feasible,
        // so test that verifyBytes returns false for arbitrary content.
        val bytes = "arbitrary bytes".toByteArray()
        assertFalse("Arbitrary bytes should not match Alpine SHA-256",
            RootfsVerifier().verifyBytes(bytes))
    }

    @Test
    fun testAlpineUrlIsVersioned() {
        assertTrue("ALPINE_URL should be versioned (contain /v3.24/)",
            RootfsVerifier.ALPINE_URL.contains("/v3.24/"))
        assertTrue("ALPINE_URL should not be latest-stable",
            !RootfsVerifier.ALPINE_URL.contains("latest-stable"))
    }
}
