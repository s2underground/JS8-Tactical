package com.js8call.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Room database for storing JS8 messages.
 */
@Database(
    entities = [MessageEntity::class],
    version = 2,
    exportSchema = false
)
abstract class MessageDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    companion object {
        private const val DATABASE_NAME = "js8_messages.db"

        @Volatile
        private var instance: MessageDatabase? = null

        fun getInstance(context: Context): MessageDatabase = instance ?: synchronized(this) {
            instance ?: buildDatabase(context).also { instance = it }
        }

        private fun buildDatabase(context: Context): MessageDatabase = Room.databaseBuilder(
            context.applicationContext,
            MessageDatabase::class.java,
            DATABASE_NAME
        )
            .fallbackToDestructiveMigration(dropAllTables = false)
            .build()
    }
}
