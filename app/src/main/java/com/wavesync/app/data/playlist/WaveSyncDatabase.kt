package com.wavesync.app.data.playlist

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [PlaylistEntity::class, PlaylistTrackEntity::class],
    version = 1,
    exportSchema = false
)
abstract class WaveSyncDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao

    companion object {
        @Volatile
        private var instance: WaveSyncDatabase? = null

        fun getInstance(context: Context): WaveSyncDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    WaveSyncDatabase::class.java,
                    "wavesync.db"
                ).build().also { instance = it }
            }
        }
    }
}
