package com.lunaplayer.ui

import android.net.Uri
import com.lunaplayer.model.JustPlusItem
import com.lunaplayer.model.MediaItem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerArtworkTest {
    private fun uri(value: String) = Uri.parse("https://example.com/$value")
    private val item = MediaItem(uri("video"), title = "Episode 2", posterUri = uri("thumb.jpg"),
        justPlus = JustPlusItem(uri("video"), "Series", "Episode 2", uri("logo.png"), uri("backdrop.jpg"),
            "tt1234567", "42", 1, 2, null, null, emptyList(), emptyList(), null))

    @Test
    fun `series and episode remain readable without logo`() {
        val result = PlayerArtwork.from(item)
        assertEquals("Series · Episode 2", result.fallbackTitle)
        assertEquals("Episode 2", result.episode)
        assertEquals(uri("logo.png"), result.logo)
        assertEquals(uri("thumb.jpg"), result.poster)
        assertEquals(uri("backdrop.jpg"), result.background)
    }

    @Test
    fun `missing thumbnail uses backdrop and duplicate titles are avoided`() {
        val movie = item.copy(title = "Movie", posterUri = null,
            justPlus = item.justPlus?.copy(seriesTitle = "Movie", episodeTitle = "Movie"))
        val result = PlayerArtwork.from(movie)
        assertEquals("Movie", result.fallbackTitle)
        assertNull(result.episode)
        assertEquals(uri("backdrop.jpg"), result.poster)
    }

    @Test
    fun `external artwork cannot request local or credentialed URIs`() {
        for (invalid in listOf("file:///private/image", "content://provider/image",
            "https://user:pass@example.com/image", "https:///image", "data:image/png;base64,test")) {
            assertNull(PlayerArtwork.remote(Uri.parse(invalid)))
        }
        assertEquals(uri("logo.png"), PlayerArtwork.remote(uri("logo.png")))
        // Для обычных локальных видео существующий механизм постеров не ограничен.
        val local = Uri.parse("content://provider/image")
        assertEquals(local, PlayerArtwork.from(item.copy(justPlus = null, posterUri = local)).poster)
    }

    @Test
    fun `logo must be at least three by two`() {
        assertTrue(PlayerArtwork.isWideLogo(300, 200))
        assertTrue(PlayerArtwork.isWideLogo(400, 100))
        assertFalse(PlayerArtwork.isWideLogo(200, 300))
        assertFalse(PlayerArtwork.isWideLogo(100, 100))
        assertFalse(PlayerArtwork.isWideLogo(100, 0))
    }

    @Test
    fun `episode numbers are kept separately from title and poster`() {
        val artwork = PlayerArtwork.from(item)
        assertEquals("Series", artwork.title)
        assertEquals("Episode 2", artwork.episode)
        assertEquals(1, artwork.seasonNumber)
        assertEquals(2, artwork.episodeNumber)
        assertEquals(uri("thumb.jpg"), artwork.poster)
    }
}
