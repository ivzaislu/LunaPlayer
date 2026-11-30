package com.lunaplayer.logic

import android.net.Uri
import com.lunaplayer.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JustPlusVariantLogicTest {
    private fun uri(value: String) = Uri.parse("https://example.com/$value")
    private val hd = JustPlusQuality("1080p", uri("hd"))
    private val sd = JustPlusQuality("720p", uri("sd"))
    private val uhd = JustPlusQuality("4K UHD", uri("4k"))
    private val subs = listOf(SubtitleItem(uri("sub.srt"), name = "Sub"))
    private val voiceSubs = listOf(SubtitleItem(uri("dub.srt"), name = "Dub"))
    private val voices = listOf(
        JustPlusVoice("Original", hd.uri, listOf(sd, hd, uhd), subs),
        JustPlusVoice("MVO | LostFilm", uri("dub"), listOf(
            JustPlusQuality("HD 1080", uri("dub-hd")), JustPlusQuality("720", uri("dub-sd"))
        ), voiceSubs)
    )
    private val item = MediaItem(hd.uri, title = "Episode", absoluteIndex = 3,
        startPositionMs = 45678, uuid = "episode-3", headers = mapOf("Referer" to "test"),
        subtitles = subs, justPlus = JustPlusItem(hd.uri, "Series", "Episode", null, null,
            null, null, 1, 4, 45678, null, listOf(sd, hd, uhd), voices, "Original"))

    @Test
    fun `external quality keeps identity metadata and position`() {
        val changed = JustPlusVariantLogic.quality(item, "720p")
        assertEquals(sd.uri, changed.uri)
        assertEquals(item.copy(uri = sd.uri), changed)
        assertEquals("720p", JustPlusVariantLogic.currentQuality(changed)?.label)
        assertEquals(listOf("4K UHD", "1080p", "720p"),
            JustPlusVariantLogic.sortedQualities(item).map { it.label })
    }

    @Test
    fun `resolution carries across labels and missing variant leaves original`() {
        assertEquals(2160, JustPlusVariantLogic.resolution("4K"))
        assertEquals(4320, JustPlusVariantLogic.resolution("8K"))
        assertEquals(uhd.uri, JustPlusVariantLogic.quality(item, "2160p", true).uri)
        assertSame(item, JustPlusVariantLogic.quality(item, "480p", true))
    }

    @Test
    fun `voice switch uses voice subtitles and keeps matching quality`() {
        val changed = JustPlusVariantLogic.voice(item, "LostFilm", "1080p", true)
        assertEquals(uri("dub-hd"), changed.uri)
        assertEquals("MVO | LostFilm", changed.justPlus?.voiceLabel)
        assertEquals(voiceSubs, changed.subtitles)
        assertEquals(item.uuid, changed.uuid)
        assertEquals(item.absoluteIndex, changed.absoluteIndex)
        assertEquals(item.startPositionMs, changed.startPositionMs)
        assertEquals(item.headers, changed.headers)
        assertEquals(uri("dub-sd"), JustPlusVariantLogic.quality(changed, "720p", true).uri)
    }

    @Test
    fun `voice without preferred resolution falls back to default and unknown voice is ignored`() {
        assertEquals(uri("dub"), JustPlusVariantLogic.voice(item, "MVO | LostFilm", "4K").uri)
        assertSame(item, JustPlusVariantLogic.voice(item, "Other"))
    }
}
