package com.lunaplayer.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Dao
interface VideoSettingsDao {
    @Query("SELECT * FROM video_settings WHERE uri = :uri")
    suspend fun getSettings(uri: String): VideoSettings?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSettings(settings: VideoSettings)

    @Query("DELETE FROM video_settings WHERE lastUpdated < :timestamp")
    suspend fun deleteOldSettings(timestamp: Long)
}

@Database(entities = [VideoSettings::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun videoSettingsDao(): VideoSettingsDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        // Описываем миграцию: добавляем две новые колонки типа INTEGER (Long в Kotlin)
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE video_settings ADD COLUMN lastPosition INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE video_settings ADD COLUMN duration INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE video_settings ADD COLUMN audioTrackId TEXT")
                db.execSQL("ALTER TABLE video_settings ADD COLUMN subtitleTrackId TEXT")
            }
        }

        // Сохраняем историю и дорожки, удаляя только колонки стереоскопии.
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE video_settings_new (uri TEXT NOT NULL PRIMARY KEY, lastUpdated INTEGER NOT NULL, lastPosition INTEGER NOT NULL, duration INTEGER NOT NULL, audioTrackId TEXT, subtitleTrackId TEXT)")
                db.execSQL("INSERT INTO video_settings_new (uri, lastUpdated, lastPosition, duration, audioTrackId, subtitleTrackId) SELECT uri, lastUpdated, lastPosition, duration, audioTrackId, subtitleTrackId FROM video_settings")
                db.execSQL("DROP TABLE video_settings")
                db.execSQL("ALTER TABLE video_settings_new RENAME TO video_settings")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    // Имя файла базы сохраняется: переименование без миграции потеряет историю просмотра.
                    AppDatabase::class.java, "ddd_player_db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3) // Добавляем миграцию
                    .fallbackToDestructiveMigrationOnDowngrade(true) // На случай отката версий
                    .build().also { instance = it }
            }
        }
    }
}