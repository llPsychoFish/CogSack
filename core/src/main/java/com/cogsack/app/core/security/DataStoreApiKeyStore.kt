package com.cogsack.app.core.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.Base64
import kotlinx.coroutines.flow.first

/**
 * [ApiKeyStore] backed by Jetpack Preferences DataStore. Only ciphertext
 * and IVs (Base64, [java.util.Base64] so JVM unit tests can exercise this
 * class) are persisted; the AES key itself never leaves the Android
 * Keystore (see [KeystoreAesGcmCipher]).
 *
 * An entry that fails to decrypt — key invalidated, restored without its
 * Keystore key, or tampered with — is purged and reported as absent, so
 * the user simply re-enters the key instead of hitting a crash loop.
 */
class DataStoreApiKeyStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: AesGcmCipher,
) : ApiKeyStore {

    override suspend fun getKey(provider: String): String? {
        val prefs = dataStore.data.first()
        val cipherB64 = prefs[cipherTextKey(provider)] ?: return null
        val ivB64 = prefs[ivKey(provider)] ?: return null
        return try {
            val payload = EncryptedPayload(
                cipherText = Base64.getDecoder().decode(cipherB64),
                iv = Base64.getDecoder().decode(ivB64),
            )
            cipher.decrypt(payload)
        } catch (t: Throwable) {
            if (isUndecryptable(t)) {
                removeKey(provider)
                null
            } else {
                throw t
            }
        }
    }

    override suspend fun putKey(provider: String, key: String) {
        val payload = cipher.encrypt(key)
        dataStore.edit { prefs ->
            prefs[cipherTextKey(provider)] = Base64.getEncoder().encodeToString(payload.cipherText)
            prefs[ivKey(provider)] = Base64.getEncoder().encodeToString(payload.iv)
        }
    }

    override suspend fun removeKey(provider: String) {
        dataStore.edit { prefs ->
            prefs.remove(cipherTextKey(provider))
            prefs.remove(ivKey(provider))
        }
    }

    override suspend fun hasKey(provider: String): Boolean = getKey(provider) != null

    private fun cipherTextKey(provider: String) = stringPreferencesKey("${provider}_ct")
    private fun ivKey(provider: String) = stringPreferencesKey("${provider}_iv")
}
