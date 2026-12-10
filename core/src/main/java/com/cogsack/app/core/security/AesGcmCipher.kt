package com.cogsack.app.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Ciphertext plus the IV that produced it (AES-GCM IVs must never repeat). */
class EncryptedPayload(
    val cipherText: ByteArray,
    val iv: ByteArray,
)

/**
 * Authenticated-encryption seam for [DataStoreApiKeyStore].
 *
 * The production implementation ([KeystoreAesGcmCipher]) keeps the key inside
 * the Android Keystore; JVM unit tests supply a software key instead, since
 * the Keystore does not exist off-device.
 */
interface AesGcmCipher {
    fun encrypt(plaintext: String): EncryptedPayload
    fun decrypt(payload: EncryptedPayload): String
}

/**
 * AES-256-GCM with a key generated in the Android Keystore. Key material
 * never leaves the Keystore service (and stays in secure hardware on
 * devices that have it); the app only holds a [SecretKey] handle.
 *
 * Backup caution: Keystore keys do not survive backup/restore or device
 * transfer, so stored ciphertexts must be excluded from backup rules
 * and undecryptable entries are purged rather than crash-looping.
 */
class KeystoreAesGcmCipher(private val keyAlias: String = KEY_ALIAS) : AesGcmCipher {

    override fun encrypt(plaintext: String): EncryptedPayload {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val cipherText = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv ?: error("AndroidKeyStore GCM cipher returned no IV")
        return EncryptedPayload(cipherText, iv)
    }

    override fun decrypt(payload: EncryptedPayload): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(TAG_BITS, payload.iv),
        )
        return cipher.doFinal(payload.cipherText).toString(Charsets.UTF_8)
    }

    /**
     * Returns the existing Keystore key, generating it on first use.
     * Generating unconditionally would replace the key and orphan every
     * ciphertext written so far, hence the existing-key check.
     */
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val KEY_ALIAS: String = "cogsack_api_keys"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
    }
}

/**
 * True when [t] means stored ciphertext can no longer be decrypted with the
 * current Keystore key (key invalidated by biometric/lock-screen change,
 * backup restore onto a device without the key, or tampered data).
 * Callers treat this as "no key" and purge the entry.
 */
internal fun isUndecryptable(t: Throwable): Boolean = t is KeyPermanentlyInvalidatedException ||
    t is AEADBadTagException ||
    t is BadPaddingException ||
    t is IllegalArgumentException // malformed Base64 in the stored value
