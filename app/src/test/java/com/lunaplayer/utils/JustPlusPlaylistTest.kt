package com.lunaplayer.utils

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class JustPlusPlaylistTest {
    private fun item(url: String, configure: Bundle.() -> Unit = {}) =
        Bundle().apply { putString("uri", url); configure() }

    @Test
    fun `Lampa bundle keeps indexes headers and individual positions`() {
        val first = item("https://example.com/1.mkv") {
            putString("episode_title", "Episode 1")
            putInt("position_sec", 42)
            putLong("position_ms", 0L)
        }
        val second = item("https://example.com/2.mkv") {
            putInt("position_sec", 120)
            putInt("season", 2)
            putInt("episode", 3)
            putStringArray("headers", arrayOf("user-agent: custom", "X-Test", "value"))
            putParcelableArray("subtitles", arrayOf(Bundle().apply {
                putString("uri", "https://example.com/sub.srt")
                putString("label", "Russian")
                putString("language", "ru")
                putBoolean("selected", true)
            }))
        }
        val root = Bundle().apply {
            putString("title", "Series")
            putString("logo", "https://example.com/logo.png")
            putParcelableArray("items", arrayOf(first, second))
            putInt("start_index", 1)
            putBoolean("ask_resume", false)
            putInt("report_interval_sec", 10)
            putStringArray("headers", arrayOf("User-Agent", "root", "Referer: https://example.com"))
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/1.mkv")).putExtra("playlist", root)
        val session = requireNotNull(IntentUtils.parseJustPlusPlaylist(intent))
        assertEquals(1, session.startIndex)
        assertEquals(false, session.askResume)
        assertEquals(30_000L, session.reportIntervalMs)
        assertEquals(0L, session.items[0].justPlus?.positionMs)
        assertEquals(120_000L, session.items[1].startPositionMs)
        assertEquals("Series", session.items[1].justPlus?.seriesTitle)
        assertEquals(3, session.items[1].justPlus?.episode)
        assertEquals(mapOf("user-agent" to "custom", "Referer" to "https://example.com", "X-Test" to "value"), session.items[1].headers)
        assertEquals("ru", session.items[1].subtitles.single().language)
        assertEquals(true, session.items[1].subtitles.single().selected)
        assertEquals(1, IntentUtils.parseIntent(RuntimeEnvironment.getApplication(), intent).second)
    }

    @Test
    fun `quality marked selected overrides base uri`() {
        val root = Bundle().apply {
            putParcelableArray("items", arrayOf(item("https://example.com/base") {
                putParcelableArray("qualities", arrayOf(Bundle().apply {
                    putString("label", "1080p")
                    putString("uri", "https://example.com/hd")
                    putBoolean("selected", true)
                }))
            }))
        }
        val session = requireNotNull(IntentUtils.parseJustPlusPlaylist(Intent().putExtra("playlist", root)))
        assertEquals("https://example.com/hd", session.items.single().uri.toString())
        assertEquals("https://example.com/base", session.items.single().justPlus?.sourceUri.toString())
        assertNull(session.items.single().justPlus?.positionMs)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid start index is rejected instead of shifted`() {
        val root = Bundle().apply {
            putParcelableArray("items", arrayOf(item("https://example.com/video")))
            putInt("start_index", 1)
        }
        IntentUtils.parseJustPlusPlaylist(Intent().putExtra("playlist", root))
    }

    @Test
    fun `legacy intent is not a JustPlus launch`() {
        assertNull(IntentUtils.parseJustPlusPlaylist(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/video"))))
    }
}
