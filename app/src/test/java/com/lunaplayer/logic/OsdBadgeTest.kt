package com.lunaplayer.logic

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.lunaplayer.utils.MediaFormatHelper
import com.lunaplayer.viewmodel.TrackOption
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OsdBadgeTest {
    private fun option(format: Format?, off: Boolean = false) =
        TrackOption(format, null, 1, null, 0, off)

    @Test
    fun `video badge shows short dimensions and real frame rate`() {
        val f = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(1920).setHeight(1080).build()
        assertEquals("1080p · AVC · 24fps", MediaFormatHelper.shortVideoBadge(f, 24f))
        assertEquals("1080p · AVC", MediaFormatHelper.shortVideoBadge(f, -1f))
    }

    @Test
    fun `Dolby Vision profile is not repeated`() {
        val f = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.07.06").setWidth(3840).setHeight(2160).build()
        assertEquals("2160p · 23.976fps · DV.7", MediaFormatHelper.shortVideoBadge(f, 23.976f))
    }

    @Test
    fun `unknown language and same channel count do not clutter audio`() {
        val f = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setChannelCount(2).setLanguage("und").setLabel("Track 1").build()
        assertEquals("AAC 2.0 → PCM", TrackLogic.audioBadge(option(f), "PCM stereo"))
    }

    @Test
    fun `downmix output and known language remain visible`() {
        val f = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3)
            .setChannelCount(6).setLanguage("ru").build()
        assertEquals("RU · AC3 5.1 → PCM 2.0", TrackLogic.audioBadge(option(f), "PCM stereo"))
        assertEquals("RU · AC3 5.1", TrackLogic.audioBadge(option(f), "AC3 5.1"))
    }

    @Test
    fun `off tracks are hidden and subtitle language is compact`() {
        val f = Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
            .setLanguage("ru").build()
        assertEquals("", TrackLogic.subtitleBadge(option(null, true)))
        assertEquals("", TrackLogic.audioBadge(option(null, true), "PCM stereo"))
        assertEquals("RU", TrackLogic.subtitleBadge(option(f)))
    }
}
