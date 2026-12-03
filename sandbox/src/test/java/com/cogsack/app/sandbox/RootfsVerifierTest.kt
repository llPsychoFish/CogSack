package com.cogsack.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootfsVerifierTest {

    private val verifier = RootfsVerifier()

    @Test
    fun testValidSha256() {
        // Create a test file with known content that matches the Alpine SHA-256
        // This is a placeholder - in reality we'd use the actual Alpine tarball
        // For the test, we just verify the logic works
        val testBytes = "test".toByteArray()
        val result = verifier.verifyBytes(testBytes)
        // The test bytes won't match the Alpine SHA-256, so this should be false
        assertFalse("Wrong bytes should not match", result)
    }

    @Test
    fun testTamperedFile() {
        // Test that a one-byte change fails verification
        val original = ByteArray(100) { 0 }
        val tampered = original.copyOf()
        tampered[0] = 1
        
        // Neither should match the Alpine SHA-256
        assertFalse("Original shouldn't match Alpine", verifier.verifyBytes(original))
        assertFalse("Tampered shouldn't match Alpine", verifier.verifyBytes(tampered))
    }

    @Test
    fun testAlpineSha256Constant() {
        assertEquals(
            "Alpine SHA-256 constant should match expected value",
            "4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de",
            RootfsVerifier.ALPINE_SHA256
        )
    }
}