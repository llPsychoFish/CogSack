package com.cogsack.app.tools.web

import com.cogsack.app.core.di.IoDispatcher
import com.cogsack.app.core.security.ApiKeyStore
import com.cogsack.app.core.time.Clock
import com.cogsack.app.tools.web.providers.DuckDuckGoHtmlSearchProvider
import com.cogsack.app.tools.web.providers.TavilySearchProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.OkHttpClient

/**
 * Hilt bindings for `:tools-web` (03-01). The shared [OkHttpClient] gets
 * explicit timeouts: search/fetch must fail fast into the factory's visible
 * degradation path instead of hanging Ask mode.
 */
@Module
@InstallIn(SingletonComponent::class)
object ToolsWebModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Provides
    @Singleton
    fun provideTavilySearchProvider(
        apiKeyStore: ApiKeyStore,
        httpClient: OkHttpClient,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): TavilySearchProvider = TavilySearchProvider(apiKeyStore, httpClient, ioDispatcher)

    @Provides
    @Singleton
    fun provideDuckDuckGoSearchProvider(
        httpClient: OkHttpClient,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): DuckDuckGoHtmlSearchProvider = DuckDuckGoHtmlSearchProvider(httpClient, ioDispatcher)

    @Provides
    @Singleton
    fun provideSearchProviderFactory(
        tavily: TavilySearchProvider,
        duckDuckGo: DuckDuckGoHtmlSearchProvider,
        apiKeyStore: ApiKeyStore,
    ): SearchProviderFactory = SearchProviderFactory(tavily, duckDuckGo, apiKeyStore)

    @Provides
    @Singleton
    fun provideHtmlCleaner(): HtmlCleaner = HtmlCleaner()

    @Provides
    @Singleton
    fun provideFetcher(
        httpClient: OkHttpClient,
        cleaner: HtmlCleaner,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
        clock: Clock,
    ): Fetcher = HttpFetcher(httpClient, cleaner, ioDispatcher, clock, skipIpValidation = false)

    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 20L
}
