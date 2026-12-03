package com.cogsack.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the shared process helper on the host JVM — no device needed. */
class ProotRunnerTest {

    @Test
    fun testTimeoutKillsProcess() {
        val started = System.currentTimeMillis()
        val result = execProcess(
            command = listOf("/bin/sh", "-c", "sleep 5"),
            timeoutMs = 200
        )
        val elapsed = System.currentTimeMillis() - started

        assertTrue("timedOut flag must be set", result.timedOut)
        assertTrue("must return well before the 5s sleep (took ${elapsed}ms)", elapsed < 3_000)
        assertEquals("timed-out process must not report success", 0 != result.exitCode, true)
    }

    @Test
    fun testOutputCapTruncates() {
        val limit = 64
        val result = execProcess(
            command = listOf("/bin/sh", "-c", "yes abcdefghijklmnop"),
            timeoutMs = 5_000,
            maxOutputBytes = limit
        )

        assertEquals(limit + TRUNCATION_MARKER.length, result.stdout.length)
        assertTrue("marker must be present", result.stdout.endsWith(TRUNCATION_MARKER))
        assertFalse("chatty process must not be left running", result.timedOut)
    }

    @Test
    fun testExitCodeAndStdoutCapture() {
        val result = execProcess(listOf("/bin/sh", "-c", "printf hello"))
        assertEquals(0, result.exitCode)
        assertEquals("hello", result.stdout)
        assertFalse(result.timedOut)
    }

    @Test
    fun testFailureExitCodeIsCaptured() {
        val result = execProcess(listOf("/bin/sh", "-c", "printf oops; exit 7"))
        assertEquals(7, result.exitCode)
        assertEquals("oops", result.stdout)
    }

    @Test
    fun testEnvironmentIsPassedToChild() {
        val result = execProcess(
            command = listOf("/bin/sh", "-c", "printf \"\$PROOT_LOADER\""),
            env = mapOf("PROOT_LOADER" to "/data/app/libproot-loader.so")
        )
        assertEquals("/data/app/libproot-loader.so", result.stdout)
    }
}
