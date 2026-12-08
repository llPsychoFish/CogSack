package com.cogsack.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Schema is exported to `data/schemas` (see the ksp block in data/build.gradle.kts)
 * so every future migration has a baseline to test against.
 */
@Database(
    entities = [ConversationEntity::class, MessageEntity::class],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
}
