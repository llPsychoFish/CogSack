package com.cogsack.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema is exported to `data/schemas` (see the ksp block in data/build.gradle.kts)
 * so every future migration has a baseline to test against.
 *
 * v2 adds the model library (`models`); v1 databases exist on dev installs, so the
 * migration is real rather than destructive.
 */
@Database(
    entities = [ConversationEntity::class, MessageEntity::class, ModelEntity::class],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun modelDao(): ModelDao

    companion object {
        /** Must stay byte-compatible with the generated `data/schemas/.../2.json`. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `models` (
                        `path` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `architecture` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `fileType` TEXT NOT NULL,
                        `blockCount` INTEGER NOT NULL,
                        `contextLength` INTEGER NOT NULL,
                        `headCount` INTEGER NOT NULL,
                        `headCountKv` INTEGER NOT NULL,
                        `embeddingLength` INTEGER NOT NULL,
                        `nCtx` INTEGER NOT NULL,
                        `nThreads` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        `lastUsedAt` INTEGER NOT NULL,
                        `downloadUrl` TEXT,
                        `downloadStatus` TEXT NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `totalBytes` INTEGER NOT NULL,
                        `expectedSha256` TEXT,
                        `downloadError` TEXT,
                        PRIMARY KEY(`path`)
                    )
                    """.trimIndent()
                )
            }
        }
    }
}
