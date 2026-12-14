package com.cogsack.app.di

import com.cogsack.app.download.DownloadController
import com.cogsack.app.download.DownloadStarter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadModule {

    @Binds
    @Singleton
    abstract fun bindDownloadStarter(impl: DownloadController): DownloadStarter
}
