package com.cogsack.app.sandbox

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SpikeBTest {

    private val tag = "SpikeBTest"
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val nativeLibDir: File
        get() = File(context.applicationInfo.nativeLibraryDir)

    private val externalDir: File
        get() = context.getExternalFilesDir(null)
            ?: throw AssertionError("getExternalFilesDir(null) returned null")

    /** Proves exec from the app process on a real device (baseline). */
    @Test
    fun testToyboxEcho() {
        val pb = ProcessBuilder("/system/bin/toybox", "echo", "tracer-ok")
        pb.redirectErrorStream(true)
        val process = pb.start()
        val output = process.inputStream.readBytes().decodeToString().trim()
        val exitCode = process.waitFor()

        assertEquals("Toybox echo should return 0", 0, exitCode)
        assertEquals("Toybox echo should output tracer-ok", "tracer-ok", output)
    }

    /**
     * Full Spike B: verify the pinned Alpine tarball, extract it, then run
     * /bin/echo hello inside the rootfs through proot from the app process.
     * Missing prerequisites FAIL the test — a silent return would be a false pass.
     */
    @Test
    fun testProotEchoHelloInAlpineRootfs() {
        val proot = File(nativeLibDir, "libproot.so")
        val loader = File(nativeLibDir, "libproot-loader.so")
        val tarball = File(externalDir, RootfsVerifier.ALPINE_FILENAME)
        // Internal app storage: FUSE-backed external storage cannot create
        // symlinks, so extract into app-private internal storage.
        val rootfs = File(context.filesDir, "rootfs")

        assertTrue("libproot.so not extracted to ${proot.path}", proot.exists())
        assertTrue("libproot-loader.so not extracted to ${loader.path}", loader.exists())
        assertTrue(
            "Alpine tarball missing at ${tarball.path}; push it there with adb",
            tarball.exists()
        )
        assertTrue(
            "SHA-256 mismatch — refusing to extract an unverified rootfs: ${tarball.path}",
            RootfsVerifier().verify(tarball)
        )

        rootfs.deleteRecursively()
        RootfsExtractor.extract(tarball, rootfs)
        // /bin/echo is a symlink to /bin/busybox. File.exists() would resolve
        // that absolute symlink against the device root, not the rootfs, so
        // check the real busybox file and the presence of the link entry.
        assertTrue("/bin/busybox missing after extraction", File(rootfs, "bin/busybox").exists())
        assertTrue(
            "bin/echo entry missing after extraction",
            File(rootfs, "bin").list()?.contains("echo") == true
        )

        // AGP only packages lib*.so, so proot's NEEDED libtalloc.so.2 is
        // staged under its SONAME in app-private storage for the linker.
        val stagedLibs = File(context.filesDir, "sandbox/lib").apply { mkdirs() }
        mapOf(
            "libtalloc.so" to "libtalloc.so.2",
            "libandroid-shmem.so" to "libandroid-shmem.so"
        ).forEach { (source, soname) ->
            File(nativeLibDir, source).copyTo(File(stagedLibs, soname), overwrite = true)
        }

        val command = listOf(proot.path, "-r", rootfs.path, "-0", "/bin/echo", "hello")
        val pb = ProcessBuilder(command)
        pb.environment()["PROOT_LOADER"] = loader.path
        pb.environment()["LD_LIBRARY_PATH"] = stagedLibs.path
        pb.environment()["TMPDIR"] = context.cacheDir.absolutePath
        val process = pb.start()
        val output = process.inputStream.readBytes().decodeToString().trim()
        val errors = process.errorStream.readBytes().decodeToString().trim()
        val exitCode = process.waitFor()

        Log.i(tag, "device=${Build.MODEL} api=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.first()}")
        Log.i(tag, "command=$command PROOT_LOADER=${loader.path} extractor=RootfsExtractor")
        Log.i(tag, "rootfs_sha256=${RootfsVerifier.ALPINE_SHA256} exit=$exitCode stdout=$output")
        Log.i(tag, "stderr=$errors")

        assertEquals("proot exit code", 0, exitCode)
        assertEquals("proot stdout", "hello", output)
    }
}
