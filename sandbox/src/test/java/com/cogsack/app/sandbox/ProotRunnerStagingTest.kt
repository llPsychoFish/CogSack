package com.cogsack.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProotRunnerStagingTest {

    @Test
    fun testSonameMapContainsExpectedMappings() {
        assertEquals("libtalloc.so.2", ProotRunnerStagingTest.sonameFor("libtalloc.so"))
        assertEquals("libbusybox.so.1", ProotRunnerStagingTest.sonameFor("libbusybox.so.1.38.0"))
        assertEquals("libproot.so", ProotRunnerStagingTest.sonameFor("libproot.so"))
        assertEquals("libandroid-shmem.so", ProotRunnerStagingTest.sonameFor("libandroid-shmem.so"))
    }

    @Test
    fun testSonameMapHasNoEmptyValues() {
        for ((packaged, soname) in SONAME_MAP) {
            assertTrue("Packaged lib '$packaged' must map to non-empty SONAME", soname.isNotEmpty())
            assertTrue("SONAME '$soname' must start with lib", soname.startsWith("lib"))
        }
    }

    companion object {
        fun sonameFor(packaged: String): String {
            return SONAME_MAP[packaged] ?: ""
        }
    }
}
