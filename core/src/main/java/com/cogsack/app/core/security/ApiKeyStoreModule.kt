package com.cogsack.app.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/** File holding encrypted API keys; excluded from backup/device transfer. */
internal const val API_KEYS_DATASTORE_FILE: String = "api_keys.preferences_pb"

/**
 * Hilt bindings for the encrypted API-key store (ADR-0006).
 *
 * The DataStore is built with [PreferenceDataStoreFactory] against a file in
 * internal storage rather than the `preferencesDataStore` Context delegate:
 * the factory form keeps the store constructible in JVM unit tests and makes
 * the backup-excluded file explicit.
 */
@Module
@InstallIn(SingletonComponent::class)
object ApiKeyStoreModule {

    @Provides
    @Singleton
    fun provideApiKeyDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { File(context.filesDir, API_KEYS_DATASTORE_FILE) },
    )

    @Provides
    @Singleton
    fun provideAesGcmCipher(): AesGcmCipher = KeystoreAesGcmCipher()

    @Provides
    @Singleton
    fun provideApiKeyStore(
        dataStore: DataStore<Preferences>,
        cipher: AesGcmCipher,
    ): ApiKeyStore = DataStoreApiKeyStore(dataStore, cipher)
}
