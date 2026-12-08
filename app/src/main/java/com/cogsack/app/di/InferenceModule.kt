package com.cogsack.app.di

import android.content.Context
import com.cogsack.app.inference.LlamaEngine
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
    fun provideLlamaEngine(@ApplicationContext context: Context): LlamaEngine = LlamaEngine(context)

    @Provides
    @Singleton
    fun provideModelManager(@ApplicationContext context: Context): ModelManager = ModelManager(context)
}
