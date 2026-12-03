package com.cogsack.app.sandbox

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException

class RootfsVerifier {

    companion object {
        // Alpine minirootfs 3.24.4 aarch64 SHA-256
        const val ALPINE_SHA256 = "4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de"
        const val ALPINE_FILENAME = "alpine-minirootfs-3.24.4-aarch64.tar.gz"
        const val ALPINE_URL = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz"
    }

    @Throws(IOException::class, NoSuchAlgorithmException::class)
    fun verify(file: File): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        FileInputStream(file).use { input ->
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        return hash.equals(ALPINE_SHA256, ignoreCase = true)
    }

    fun verifyBytes(bytes: ByteArray): Boolean {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(bytes).joinToString("") { "%02x".format(it) }
            hash.equals(ALPINE_SHA256, ignoreCase = true)
        } catch (e: NoSuchAlgorithmException) {
            false
        }
    }
}