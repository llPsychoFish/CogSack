package com.cogsack.app.sandbox

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class ProotResult(
    val exitCode: Int,
    val stdout: String,
    val timedOut: Boolean
)

/**
 * Process execution shared by the Android runner and JVM unit tests.
 * Kept free of Android APIs so timeout/kill and output-cap behaviour can be
 * verified on the JVM without a device.
 */
internal fun execProcess(
    command: List<String>,
    env: Map<String, String> = emptyMap(),
    timeoutMs: Long = 30_000,
    maxOutputBytes: Int = 1024 * 1024
): ProotResult {
    require(maxOutputBytes > 0) { "maxOutputBytes must be positive" }

    val pb = ProcessBuilder(command)
    pb.environment().putAll(env)
    pb.redirectErrorStream(true)
    val process = pb.start()

    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    val inputStream = process.inputStream
    val startTime = System.currentTimeMillis()
    var timedOut = false

    try {
        while (true) {
            if (System.currentTimeMillis() - startTime >= timeoutMs) {
                timedOut = true
                destroyProcessTree(process)
                break
            }
            val available = inputStream.available()
            if (available <= 0) {
                // A fast command can exit before its output is drained; only
                // stop once the process is dead AND the stream is empty.
                if (!process.isAlive && inputStream.available() <= 0) break
                Thread.sleep(10)
                continue
            }

            val read = inputStream.read(buffer, 0, minOf(available, buffer.size))
            if (read <= 0) continue

            if (output.size() + read > maxOutputBytes) {
                val remaining = maxOutputBytes - output.size()
                if (remaining > 0) output.write(buffer, 0, remaining)
                output.write(TRUNCATION_MARKER.toByteArray())
                destroyProcessTree(process)
                break
            }
            output.write(buffer, 0, read)
        }
    } catch (e: InterruptedException) {
        destroyProcessTree(process)
        Thread.currentThread().interrupt()
    } finally {
        try {
            inputStream.close()
        } catch (e: IOException) {
            // Ignore
        }
    }

    val exitCode = try {
        process.waitFor()
    } catch (e: InterruptedException) {
        -1
    }

    return ProotResult(exitCode, output.toString("UTF-8"), timedOut)
}

internal const val TRUNCATION_MARKER = "[OUTPUT_TRUNCATED]"

/** Best-effort process-tree kill: descendants first, then the parent. */
internal fun destroyProcessTree(process: Process) {
    try {
        val pidField = process.javaClass.getDeclaredField("pid")
        pidField.isAccessible = true
        val pid = pidField.getInt(process)
        if (pid > 0) Runtime.getRuntime().exec("kill -9 -$pid").waitFor()
    } catch (e: Exception) {
        // Best effort only; destroyForcibly below is the reliable fallback.
    }
    process.destroyForcibly()
}

class ProotRunner(private val context: Context) {

    private val nativeLibraryDir: String
        get() = context.applicationInfo.nativeLibraryDir

    private val prootPath: String
        get() = "$nativeLibraryDir/libproot.so"

    private val prootLoaderPath: String
        get() = "$nativeLibraryDir/libproot-loader.so"

    private val sandboxDir: File
        get() = File(context.filesDir, "sandbox")

    private val libDir: File
        get() = File(sandboxDir, "lib")

    /**
     * Runtime copy of the packaged libraries. NOTE: this path is NOT the one
     * used by the device-verified spike (SpikeBTest execs directly from
     * nativeLibraryDir). W^X on targetSdk 29+ only guarantees exec of
     * apk_data_file in nativeLibraryDir; exec from filesDir (app_data_file)
     * remains unverified and is a Phase 4 hardening item.
     */
    private val requiredLibs = listOf(
        "libproot.so",
        "libproot-loader.so",
        "libtalloc.so",
        "libtalloc.so.2",
        "libandroid-shmem.so",
        "libbusybox.so",
        "libandroid-selinux.so",
        "libpcre2-8.so"
    )

    init {
        prepareSandbox()
    }

    private fun prepareSandbox() {
        libDir.mkdirs()
        requiredLibs.forEach { libName ->
            val src = File(nativeLibraryDir, libName)
            val dest = File(libDir, libName)
            if (src.exists() && !dest.exists()) copyFile(src, dest)
        }
    }

    private fun copyFile(src: File, dest: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
        dest.setExecutable(true)
    }

    fun exec(
        command: List<String>,
        timeoutMs: Long = 30_000,
        maxOutputBytes: Int = 1024 * 1024
    ): ProotResult = execProcess(
        command = command,
        env = mapOf(
            "PROOT_LOADER" to File(libDir, "libproot-loader.so").absolutePath,
            "LD_LIBRARY_PATH" to libDir.absolutePath
        ),
        timeoutMs = timeoutMs,
        maxOutputBytes = maxOutputBytes
    )

    fun prootCommand(rootfs: File, vararg guestCommand: String): List<String> =
        listOf(prootPath, "-r", rootfs.absolutePath, "-0") + guestCommand

    fun extractRootfs(tarballPath: String, destDir: String): ProotResult =
        exec(listOf("/system/bin/toybox", "tar", "-xzf", tarballPath, "-C", destDir))
}
