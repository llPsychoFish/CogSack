package com.cogsack.app.core.security

/**
 * Storage for user-supplied search API keys (Tavily, Exa, …).
 *
 * Implementations encrypt at rest: plaintext keys never touch disk
 * unencrypted. Keys are addressed by provider name ("tavily", "exa",
 * "brave", "serper").
 *
 * See ADR-0006 for why this is DataStore + Android Keystore AES-GCM
 * instead of Jetpack `security-crypto` (deprecated in 1.1.0).
 */
interface ApiKeyStore {
    /** Decrypted key for [provider], or null if none stored / undecryptable. */
    suspend fun getKey(provider: String): String?

    /** Encrypts and stores [key] for [provider], replacing any previous key. */
    suspend fun putKey(provider: String, key: String)

    /** Deletes the stored key for [provider], if any. */
    suspend fun removeKey(provider: String)

    /** True if a usable (decryptable) key exists for [provider]. */
    suspend fun hasKey(provider: String): Boolean
}
