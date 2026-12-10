package com.cogsack.app.tools.web

import com.cogsack.app.core.security.ApiKeyStore

/** Map-backed [ApiKeyStore] fake for provider tests. */
class FakeApiKeyStore(
    initial: Map<String, String> = emptyMap(),
) : ApiKeyStore {
    private val keys = initial.toMutableMap()

    override suspend fun getKey(provider: String): String? = keys[provider]
    override suspend fun putKey(provider: String, key: String) {
        keys[provider] = key
    }
    override suspend fun removeKey(provider: String) {
        keys.remove(provider)
    }
    override suspend fun hasKey(provider: String): Boolean = keys.containsKey(provider)
}
