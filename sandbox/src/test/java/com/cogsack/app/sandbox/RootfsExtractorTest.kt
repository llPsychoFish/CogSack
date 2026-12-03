package com.cogsack.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

class RootfsExtractorTest {

    @Test
    fun extractsFilesDirectoriesAndSymlinks() {
        val work = Files.createTempDirectory("rootfs-extractor-test").toFile()
        val src = File(work, "src").apply { mkdirs() }
        File(src, "bin").mkdirs()
        File(src, "bin/tool").writeText("payload")
        Files.createSymbolicLink(File(src, "bin/alias").toPath(), Paths.get("tool"))

        val tarball = File(work, "rootfs.tar.gz")
        val pack = ProcessBuilder("tar", "-czf", tarball.path, "-C", src.path, ".")
            .redirectErrorStream(true).start()
        assertEquals("fixture tar failed: ${String(pack.inputStream.readBytes())}", 0, pack.waitFor())

        val dest = File(work, "dest")
        RootfsExtractor.extract(tarball, dest)

        assertEquals("payload", File(dest, "bin/tool").readText())
        assertTrue("alias must remain a symlink", Files.isSymbolicLink(File(dest, "bin/alias").toPath()))
        assertEquals("tool", Files.readSymbolicLink(File(dest, "bin/alias").toPath()).toString())
    }
}
