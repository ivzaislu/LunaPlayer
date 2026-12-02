package com.lunaplayer.logic

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.viewmodel.TrackOption

// Format.Builder нормализует код языка через Android API - нужен Robolectric
@RunWith(RobolectricTestRunner::class)
class TrackLogicTest {

    private fun audio(label: String?, language: String?, mime: String, channels: Int) =
        Format.Builder()
            .setLabel(label)
            .setLanguage(language)
            .setSampleMimeType(mime)
            .setChannelCount(channels)
            .build()

    private fun option(format: Format?, nameFromMeta: String? = null, isOff: Boolean = false) =
        TrackOption(format, nameFromMeta, 1, null, 0, isOff)

    @Test
    fun `track menu separates name and technical details without losing identity`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val track = option(audio("Original", "en", MimeTypes.AUDIO_AC3, 6), " Studio ")
        val menu = TrackLogic.trackMenuItem(track, context, "4", true)
        assertEquals("4", menu.id)
        assertEquals("Studio", menu.title)
        assertEquals("AC3 5.1 · en", menu.description)
        assertEquals(track, menu.data)
        assertTrue(menu.isSelected)
    }

    @Test
    fun `track menu keeps off item free of technical description`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val menu = TrackLogic.trackMenuItem(option(null, isOff = true), context, "0", true)
        assertEquals(context.getString(com.lunaplayer.R.string.track_off), menu.title)
        assertNull(menu.description)
        assertTrue(menu.isSelected)
    }

    @Test
    fun `signature contains name, language, codec and channels`() {
        val format = audio("DUB Mosfilm", "ru", MimeTypes.AUDIO_AC3, 6)
        assertEquals("DUB Mosfilm|ru|${MimeTypes.AUDIO_AC3}|6", TrackLogic.audioTrackSignature(option(format)))
    }

    @Test
    fun `name from file metadata has priority over the player label`() {
        val format = audio("Label", "en", MimeTypes.AUDIO_AAC, 2)
        assertEquals(
            "Meta name|en|${MimeTypes.AUDIO_AAC}|2",
            TrackLogic.audioTrackSignature(option(format, nameFromMeta = "  Meta name "))
        )
    }

    @Test
    fun `same track in different videos has the same signature`() {
        val a = audio("Original", "en", MimeTypes.AUDIO_E_AC3, 6)
        val b = audio("Original", "en", MimeTypes.AUDIO_E_AC3, 6)
        assertEquals(TrackLogic.audioTrackSignature(option(a)), TrackLogic.audioTrackSignature(option(b)))
        val stereo = audio("Original", "en", MimeTypes.AUDIO_E_AC3, 2)
        assertNotEquals(TrackLogic.audioTrackSignature(option(a)), TrackLogic.audioTrackSignature(option(stereo)))
    }

    @Test
    fun `missing language becomes und and newlines are removed`() {
        val format = audio("Two\nlines", null, MimeTypes.AUDIO_AAC, 2)
        assertEquals("Two lines|und|${MimeTypes.AUDIO_AAC}|2", TrackLogic.audioTrackSignature(option(format)))
    }

    @Test
    fun `off item has no signature`() {
        assertNull(TrackLogic.audioTrackSignature(option(null, isOff = true)))
        assertNull(TrackLogic.audioTrackSignature(option(null)))
    }

    // Субтитры: пункт "Выкл" первым, как в extractSubtitleTracks
    private fun sub(language: String?, flags: Int = 0) =
        option(Format.Builder().setLanguage(language).setSelectionFlags(flags).setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build())

    private val subs = listOf(
        option(null, isOff = true),
        sub("en"),
        sub("ru", C.SELECTION_FLAG_FORCED),
        sub("ru"),
        sub("en", C.SELECTION_FLAG_FORCED)
    )

    private fun auto(mode: Int, langs: List<String> = emptyList(), audio: String? = null, options: List<TrackOption> = subs) =
        TrackLogic.autoSubtitleIndex(options, mode, langs, audio)

    @Test
    fun `default mode keeps the player choice`() {
        assertNull(auto(SettingsRepository.SUB_AUTO_DEFAULT, listOf("ru")))
    }

    @Test
    fun `off mode selects the off item`() {
        assertEquals(0, auto(SettingsRepository.SUB_AUTO_OFF))
    }

    @Test
    fun `full mode prefers the language and skips forced tracks`() {
        assertEquals(3, auto(SettingsRepository.SUB_AUTO_FULL, listOf("rus")))
        assertEquals(1, auto(SettingsRepository.SUB_AUTO_FULL, listOf("de", "en-US")))
    }

    @Test
    fun `full mode without a language match uses the default flag then the first track`() {
        assertEquals(1, auto(SettingsRepository.SUB_AUTO_FULL, listOf("de")))
        val flagged = listOf(option(null, isOff = true), sub("en"), sub("fr", C.SELECTION_FLAG_DEFAULT))
        assertEquals(2, auto(SettingsRepository.SUB_AUTO_FULL, options = flagged))
    }

    @Test
    fun `full mode falls back to forced tracks when there are no full ones`() {
        val onlyForced = listOf(option(null, isOff = true), sub("en", C.SELECTION_FLAG_FORCED))
        assertEquals(1, auto(SettingsRepository.SUB_AUTO_FULL, listOf("ru"), options = onlyForced))
    }

    @Test
    fun `forced mode matches the audio language first`() {
        assertEquals(4, auto(SettingsRepository.SUB_AUTO_FORCED, listOf("ru"), audio = "en"))
        assertEquals(2, auto(SettingsRepository.SUB_AUTO_FORCED, listOf("ru"), audio = "ja"))
        assertEquals(2, auto(SettingsRepository.SUB_AUTO_FORCED))
    }

    @Test
    fun `forced mode turns subtitles off when there are no forced tracks`() {
        val noForced = listOf(option(null, isOff = true), sub("en"), sub("ru"))
        assertEquals(0, auto(SettingsRepository.SUB_AUTO_FORCED, listOf("ru"), audio = "ru", options = noForced))
    }

    @Test
    fun `language codes are compared without region and format`() {
        assertTrue(TrackLogic.sameLanguage("ru", "rus"))
        assertTrue(TrackLogic.sameLanguage("en-GB", "en"))
        assertFalse(TrackLogic.sameLanguage("und", "und"))
        assertFalse(TrackLogic.sameLanguage("ext", "ext"))
        assertFalse(TrackLogic.sameLanguage(null, "en"))
    }

    @Test
    fun `ordinary OSD describes input audio without output path`() {
        assertEquals("AAC 2.0", TrackLogic.sourceAudioBadge(option(audio(null, null, MimeTypes.AUDIO_AAC, 2))))
        assertEquals("RU  AC3 5.1", TrackLogic.sourceAudioBadge(option(audio(null, "ru", MimeTypes.AUDIO_AC3, 6))))
        assertEquals("", TrackLogic.sourceAudioBadge(option(null, isOff = true)))
    }

    @Test
    fun `structured video badge uses resolved FPS even when format does not declare it`() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(1920).setHeight(1080).build()
        val parts = com.lunaplayer.utils.MediaFormatHelper.videoBadgeParts(format, 23.976f)
        assertEquals("1080p", parts.resolution)
        assertEquals("AVC", parts.codec)
        assertEquals("23.976fps", parts.fps)
        assertEquals(23.976f, requireNotNull(parts.sourceFps), 0.001f)
        assertEquals("", com.lunaplayer.utils.MediaFormatHelper.videoBadgeParts(format, -1f).fps)
    }

    @Test
    fun `diagnostic color format does not guess SDR when metadata is missing`() {
        val unknown = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build()
        assertNull(com.lunaplayer.utils.MediaFormatHelper.videoColorFormat(unknown))
        val dv = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.07.06").build()
        assertEquals("DV.7", com.lunaplayer.utils.MediaFormatHelper.videoColorFormat(dv))
    }

    @Test
    fun `strict subtitle language never falls back to another language`() {
        assertEquals(0, TrackLogic.autoSubtitleIndex(subs, SettingsRepository.SUB_AUTO_FULL,
            listOf("de"), "en", strictLanguage = true))
        assertEquals(2, TrackLogic.autoSubtitleIndex(subs, SettingsRepository.SUB_AUTO_FORCED,
            listOf("ru"), "en", strictLanguage = true))
        assertEquals(3, TrackLogic.autoSubtitleIndex(subs, SettingsRepository.SUB_AUTO_DEFAULT,
            listOf("ru"), "en", strictLanguage = true, selectedIndex = 1))
        assertNull(TrackLogic.autoSubtitleIndex(subs, SettingsRepository.SUB_AUTO_DEFAULT,
            listOf("ru"), "en", strictLanguage = true, selectedIndex = 0))
    }

    @Test
    fun `automatic subtitles prefer ordinary tracks without changing requested language`() {
        val sdh = option(Format.Builder().setLanguage("ru").setLabel("Russian SDH")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build())
        val choices = listOf(option(null, isOff = true), sdh, sub("en"), sub("ru"))
        assertEquals(3, TrackLogic.autoSubtitleIndex(choices, SettingsRepository.SUB_AUTO_FULL, listOf("ru"), null))
        assertEquals(3, TrackLogic.autoSubtitleIndex(choices, SettingsRepository.SUB_AUTO_DEFAULT,
            listOf("ru"), null, selectedIndex = 1))
        assertEquals(1, TrackLogic.autoSubtitleIndex(choices.take(2), SettingsRepository.SUB_AUTO_FULL,
            listOf("ru"), null))
    }
}
