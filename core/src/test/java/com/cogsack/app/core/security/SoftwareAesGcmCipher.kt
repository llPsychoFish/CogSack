package com.cogsack.app.core.security

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Software-key cipher for JVM unit tests only. Never wire this in production:
 * key bytes would live in process memory.
 */
internal class SoftwareAesGcmCipher(private val key: SecretKey) : AesGcmCipher {

    override fun encrypt(plaintext: String): EncryptedPayload {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val cipherText = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return EncryptedPayload(cipherText, cipher.iv)
    }

    override fun decrypt(payload: EncryptedPayload): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, payload.iv))
        return cipher.doFinal(payload.cipherText).toString(Charsets.UTF_8)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128

        /** Fresh random AES-256 key generated on the JVM. Test-only. */
        fun randomKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}
