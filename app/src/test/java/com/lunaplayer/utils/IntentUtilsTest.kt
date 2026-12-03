package com.lunaplayer.utils

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class IntentUtilsTest {

    private val context = RuntimeEnvironment.getApplication()

    private val videos = arrayOf(
        Uri.parse("http://example.com/e1.mp4"),
        Uri.parse("http://example.com/e2.mp4"),
        Uri.parse("http://example.com/e3.mp4")
    )

    @Test
    fun `internal extras use Luna identity and preserve browser history and M3U probing`() {
        assertEquals("com.luna.player.settings_display_mode", IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE)
        assertEquals("com.luna.player.settings_opened_at", IntentUtils.EXTRA_SETTINGS_OPENED_AT)
        assertEquals("com.luna.player.history_kind", IntentUtils.EXTRA_HISTORY_KIND)
        assertEquals("com.luna.player.history_source", IntentUtils.EXTRA_HISTORY_SOURCE)
        assertEquals("com.luna.player.history_name", IntentUtils.EXTRA_HISTORY_NAME)
        assertEquals("com.luna.player.force_m3u", IntentUtils.EXTRA_FORCE_M3U)

        val intent = Intent().apply {
            putExtra(IntentUtils.EXTRA_HISTORY_KIND, "playlist")
            putExtra(IntentUtils.EXTRA_HISTORY_SOURCE, "https://example.com/playlist")
            putExtra(IntentUtils.EXTRA_HISTORY_NAME, "My playlist")
            putExtra(IntentUtils.EXTRA_FORCE_M3U, true)
        }
        val source = requireNotNull(IntentUtils.parseHistorySource(intent))
        assertEquals("playlist", source.kind)
        assertEquals("https://example.com/playlist", source.source)
        assertEquals("My playlist", source.name)
        assertTrue(IntentUtils.isForceM3u(intent))
        assertNull(IntentUtils.parseHistorySource(Intent()))
        assertEquals(false, IntentUtils.isForceM3u(Intent()))
    }

    @Test
    fun `single file with title, position as string, poster and headers`() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("http://example.com/video.mp4"), "video/*")
            putExtra("title", "Big Buck Bunny")
            putExtra("position", "60000")
            putExtra("thumbnail", "http://example.com/poster.jpg")
            putExtra("headers", arrayOf("Referer", "http://example.com/", "X-Token", "abc"))
        }

        val (items, startIndex) = IntentUtils.parseIntent(context, intent)
        val item = items.single()
        assertEquals(0, startIndex)
        assertEquals("Big Buck Bunny", item.title)
        assertEquals(60_000L, item.startPositionMs)
        assertEquals("http://example.com/poster.jpg", item.posterUri.toString())
        assertEquals(mapOf("Referer" to "http://example.com/", "X-Token" to "abc"), item.headers)
    }

    @Test
    fun `single file without title uses the file name`() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com/path/My%20Movie.mkv"))
        val (items, _) = IntentUtils.parseIntent(context, intent)
        assertEquals("My Movie.mkv", items.single().title)
        assertEquals(0L, items.single().startPositionMs)
    }

    @Test
    fun `playlist starts from the item matching the intent data`() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(videos[2], "video/*")
            putExtra("video_list", videos)
            putExtra("video_list.name", arrayOf("One", "Two", "Three"))
            putExtra("position", 5000L)
            // Data совпадает с элементом - start_index не используется
            putExtra("start_index", 1)
        }

        val (items, startIndex) = IntentUtils.parseIntent(context, intent)
        assertEquals(listOf("One", "Two", "Three"), items.map { it.title })
        assertEquals(2, startIndex)
        // Позиция применяется только к элементу из data
        assertEquals(listOf(0L, 0L, 5000L), items.map { it.startPositionMs })
    }

    @Test
    fun `start_index is a fallback and is clamped`() {
        val withIndex = Intent(Intent.ACTION_VIEW).apply {
            putExtra("video_list", videos)
            putExtra("start_index", 1)
        }
        assertEquals(1, IntentUtils.parseIntent(context, withIndex).second)

        val outOfRange = Intent(Intent.ACTION_VIEW).apply {
            putExtra("video_list", videos)
            putExtra("start_index", 10)
        }
        assertEquals(2, IntentUtils.parseIntent(context, outOfRange).second)

        val none = Intent(Intent.ACTION_VIEW).apply { putExtra("video_list", videos) }
        assertEquals(0, IntentUtils.parseIntent(context, none).second)
    }

    @Test
    fun `playlist titles fall back to file names`() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            putExtra("video_list", videos)
            putExtra("video_list.filename", arrayOf("first.mp4", "second.mp4", "third.mp4"))
        }
        val (items, _) = IntentUtils.parseIntent(context, intent)
        assertEquals(listOf("first.mp4", "second.mp4", "third.mp4"), items.map { it.title })
    }
    @Test
    fun `legacy parser preserves media list and selected position`() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(videos[1], "video/*")
            putExtra("video_list", videos)
            putExtra("video_list.name", arrayOf("One", "Two", "Three"))
            putExtra("position", 12000L)
        }
        val (publicItems, publicIndex) = IntentUtils.parseIntent(context, intent)
        val (legacyItems, legacyIndex) = IntentUtils.parseLegacyIntent(context, intent)
        assertEquals(publicIndex, legacyIndex)
        assertEquals(publicItems.map { it.uri }, legacyItems.map { it.uri })
        assertEquals(publicItems.map { it.title }, legacyItems.map { it.title })
        assertEquals(publicItems.map { it.startPositionMs }, legacyItems.map { it.startPositionMs })
    }

    @Test
    fun `legacy parser preserves empty intent`() {
        val (items, index) = IntentUtils.parseLegacyIntent(context, Intent(Intent.ACTION_VIEW))
        assertEquals(0, index)
        assertEquals(emptyList<Any>(), items)
    }

    @Test
    fun `shared root artwork preserves per-item override and invalid artwork fallback`() {
        val root = Bundle().apply {
            putString("title", "Series")
            putString("logo", "https://example.com/logo.png")
            putString("background", "https://example.com/bg.jpg")
            putParcelableArray("items", arrayOf(
                Bundle().apply { putString("uri", videos[0].toString()) },
                Bundle().apply {
                    putString("uri", videos[1].toString())
                    putString("title", "Override")
                    putString("logo", "https://example.com/episode.png")
                    putString("background", "file:///private.jpg")
                },
                Bundle().apply { putString("uri", videos[2].toString()) }
            ))
        }
        val playlist = requireNotNull(IntentUtils.parseJustPlusPlaylist(
            Intent(Intent.ACTION_VIEW).putExtra("playlist", root)))
        val items = playlist.items.map { requireNotNull(it.justPlus) }
        assertEquals(listOf("Series", "Override", "Series"), items.map { it.seriesTitle })
        assertEquals(listOf("https://example.com/logo.png", "https://example.com/episode.png",
            "https://example.com/logo.png"), items.map { it.logo.toString() })
        assertTrue(items.all { it.background.toString() == "https://example.com/bg.jpg" })
    }

    @Test
    fun `absent track preferences are empty but supplied invalid keys still warn`() {
        val root = Bundle().apply {
            putParcelableArray("items", arrayOf(
                Bundle().apply { putString("uri", videos[0].toString()) },
                Bundle().apply {
                    putString("uri", videos[1].toString())
                    putString("audio_index", "invalid")
                    putString("subtitle_label", null)
                },
                Bundle().apply {
                    putString("uri", videos[2].toString())
                    putInt("audio_index", 2)
                    putStringArray("subtitle_languages", emptyArray<String>())
                }
            ))
        }
        val playlist = requireNotNull(IntentUtils.parseJustPlusPlaylist(
            Intent(Intent.ACTION_VIEW).putExtra("playlist", root)))
        assertEquals(com.lunaplayer.model.JustPlusTrackPreferences(), playlist.trackPreferences)
        assertEquals(com.lunaplayer.model.JustPlusTrackPreferences(),
            playlist.items[0].justPlus?.trackPreferences)
        assertNull(playlist.items[1].justPlus?.trackPreferences?.audio?.index)
        assertTrue(playlist.warnings.any { it.contains("items[1].audio_index") })
        assertTrue(playlist.warnings.any { it.contains("items[1].subtitle_label") })
        assertEquals(2, playlist.items[2].justPlus?.trackPreferences?.audio?.index)
        assertEquals(emptyList<String>(), playlist.items[2].justPlus?.trackPreferences?.subtitle?.languages)
    }
}
