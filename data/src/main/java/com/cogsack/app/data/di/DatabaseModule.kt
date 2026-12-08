package com.cogsack.app.data.di

import android.content.Context
import androidx.room.Room
import com.cogsack.app.core.time.Clock
import com.cogsack.app.core.time.WallClock
import com.cogsack.app.data.db.AppDatabase
import com.cogsack.app.data.db.ConversationDao
import com.cogsack.app.data.db.MessageDao
import com.cogsack.app.data.repository.ConversationRepository
import com.cogsack.app.data.repository.ConversationRepositoryImpl
import com.cogsack.app.data.repository.MessageRepository
import com.cogsack.app.data.repository.MessageRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "cogsack.db").build()

    @Provides
    fun provideConversationDao(database: AppDatabase): ConversationDao = database.conversationDao()

    @Provides
    fun provideMessageDao(database: AppDatabase): MessageDao = database.messageDao()

    @Provides
    @Singleton
    fun provideClock(): Clock = WallClock
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    abstract fun bindConversationRepository(impl: ConversationRepositoryImpl): ConversationRepository

    @Binds
    abstract fun bindMessageRepository(impl: MessageRepositoryImpl): MessageRepository
}
