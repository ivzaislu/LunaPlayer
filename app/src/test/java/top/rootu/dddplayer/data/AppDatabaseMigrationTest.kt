package top.rootu.dddplayer.data

import androidx.room.Room
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppDatabaseMigrationTest {
    @Test
    fun `migration removes stereo columns and preserves playback data`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration_test.db"
        context.deleteDatabase(name)
        try {
            context.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("CREATE TABLE video_settings (uri TEXT NOT NULL PRIMARY KEY, lastUpdated INTEGER NOT NULL, inputType TEXT NOT NULL, outputMode TEXT NOT NULL, anaglyphType TEXT NOT NULL, swapEyes INTEGER NOT NULL, depth INTEGER NOT NULL, lastPosition INTEGER NOT NULL, duration INTEGER NOT NULL, audioTrackId TEXT, subtitleTrackId TEXT)")
                db.execSQL("INSERT INTO video_settings VALUES ('https://example.com/video', 123, 'SIDE_BY_SIDE', 'ANAGLYPH', 'RC_DUBOIS', 1, 5, 60000, 120000, 'audio-1', 'disabled')")
                db.version = 2
            }
            val room = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_2_3)
                .allowMainThreadQueries()
                .build()
            try {
                    room.openHelper.writableDatabase.query("SELECT * FROM video_settings").use { cursor ->
                        assertEquals(6, cursor.columnCount)
                        assertEquals(1, cursor.count)
                        cursor.moveToFirst()
                        assertEquals("https://example.com/video", cursor.getString(cursor.getColumnIndexOrThrow("uri")))
                        assertEquals(123L, cursor.getLong(cursor.getColumnIndexOrThrow("lastUpdated")))
                        assertEquals(60000L, cursor.getLong(cursor.getColumnIndexOrThrow("lastPosition")))
                        assertEquals(120000L, cursor.getLong(cursor.getColumnIndexOrThrow("duration")))
                        assertEquals("audio-1", cursor.getString(cursor.getColumnIndexOrThrow("audioTrackId")))
                        assertEquals("disabled", cursor.getString(cursor.getColumnIndexOrThrow("subtitleTrackId")))
                        assertFalse("inputType" in cursor.columnNames)
                    }
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
