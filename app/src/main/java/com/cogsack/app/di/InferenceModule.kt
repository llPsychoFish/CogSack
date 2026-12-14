package com.cogsack.app.di

import android.content.Context
import com.cogsack.app.inference.DefaultModelLoader
import com.cogsack.app.inference.LlamaEngine
import com.cogsack.app.inference.ModelCatalog
import com.cogsack.app.inference.ModelFiles
import com.cogsack.app.inference.ModelLoader
import com.cogsack.app.inference.ModelManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Phase 1 shipped LlamaEngine/ModelManager as plain classes; ChatViewModel
 * (02-01 T03) needs them injectable. LlamaEngine owns process-global native
 * model state, so it must stay a single instance — never construct another one
 * outside this graph.
 */
@Module
@InstallIn(SingletonComponent::class)
object InferenceModule {

    @Provides
    @Singleton
    fun provideLlamaEngine(): LlamaEngine = LlamaEngine()

    @Provides
    @Singleton
    fun provideModelManager(@ApplicationContext context: Context): ModelManager = ModelManager(context)

    /**
     * Same singleton as [ModelManager] — the catalog is the read-only face the chat
     * ViewModel depends on, so its RAM gate is testable without an Android runtime.
     */
    @Provides
    @Singleton
    fun provideModelCatalog(modelManager: ModelManager): ModelCatalog = modelManager

    /** Same singleton; the Models screen mutates the same files the chat reads. */
    @Provides
    @Singleton
    fun provideModelFiles(modelManager: ModelManager): ModelFiles = modelManager

    @Provides
    @Singleton
    fun provideModelLoader(engine: LlamaEngine, catalog: ModelCatalog): ModelLoader =
        DefaultModelLoader(engine, catalog)
}
