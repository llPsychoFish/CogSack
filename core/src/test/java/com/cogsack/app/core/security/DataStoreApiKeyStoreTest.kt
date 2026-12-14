package com.cogsack.app.core.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [DataStore] so the store logic is testable without Android. */
private class FakePreferencesDataStore : DataStore<Preferences> {
    val state = MutableStateFlow<Preferences>(emptyPreferences())
    override val data: Flow<Preferences> = state

    override suspend fun updateData(
        transform: suspend (t: Preferences) -> Preferences,
    ): Preferences {
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}

class DataStoreApiKeyStoreTest {

    private fun store(
        fake: FakePreferencesDataStore = FakePreferencesDataStore(),
        cipher: AesGcmCipher = SoftwareAesGcmCipher(SoftwareAesGcmCipher.randomKey()),
    ): Pair<DataStoreApiKeyStore, FakePreferencesDataStore> =
        DataStoreApiKeyStore(fake, cipher) to fake

    @Test
    fun roundTrip_putThenGetReturnsPlaintext() = runTest {
        val (store, _) = store()
        store.putKey("tavily", "tvly-secret-123")
        assertEquals("tvly-secret-123", store.getKey("tavily"))
    }

    @Test
    fun storedBytes_doNotContainPlaintextKey() = runTest {
        val (store, fake) = store()
        store.putKey("tavily", "tvly-secret-123")
        val stored = fake.state.value[stringPreferencesKey("tavily_ct")]!!
        assertFalse(stored.contains("tvly-secret-123"))
        assertFalse(stored.contains("secret"))
    }

    @Test
    fun missingKey_returnsNullAndHasKeyFalse() = runTest {
        val (store, _) = store()
        assertNull(store.getKey("tavily"))
        assertFalse(store.hasKey("tavily"))
    }

    @Test
    fun removeKey_deletesEntry() = runTest {
        val (store, _) = store()
        store.putKey("exa", "ex-secret")
        assertTrue(store.hasKey("exa"))
        store.removeKey("exa")
        assertNull(store.getKey("exa"))
        assertFalse(store.hasKey("exa"))
    }

    @Test
    fun providers_areIndependent() = runTest {
        val (store, _) = store()
        store.putKey("tavily", "t-key")
        store.putKey("exa", "e-key")
        assertEquals("t-key", store.getKey("tavily"))
        assertEquals("e-key", store.getKey("exa"))
        store.removeKey("tavily")
        assertEquals("e-key", store.getKey("exa"))
    }

    @Test
    fun overwrite_replacesPreviousKey() = runTest {
        val (store, _) = store()
        store.putKey("tavily", "old")
        store.putKey("tavily", "new")
        assertEquals("new", store.getKey("tavily"))
    }

    @Test
    fun undecryptableEntry_isPurgedAndReportedAbsent() = runTest {
        val (store, fake) = store()
        // Write under one cipher key, read back under a different one:
        // simulates a Keystore key that no longer matches the ciphertext
        // (invalidation / restore without the key).
        store.putKey("tavily", "tvly-secret")
        val wrongKeyStore = DataStoreApiKeyStore(
            fake,
            SoftwareAesGcmCipher(SoftwareAesGcmCipher.randomKey()),
        )
        assertNull(wrongKeyStore.getKey("tavily"))
        // Purged: the raw entry is gone, so a retry stays absent.
        assertNull(fake.state.value[stringPreferencesKey("tavily_ct")])
        assertFalse(store.hasKey("tavily"))
    }

    @Test
    fun malformedBase64_isPurgedAndReportedAbsent() = runTest {
        val (store, fake) = store()
        fake.edit { prefs ->
            prefs[stringPreferencesKey("tavily_ct")] = "!!!not-base64!!!"
            prefs[stringPreferencesKey("tavily_iv")] = "%%%also-bad%%%"
        }
        assertNull(store.getKey("tavily"))
        assertNull(fake.state.value[stringPreferencesKey("tavily_ct")])
    }
}
