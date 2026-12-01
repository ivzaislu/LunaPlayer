package com.lunaplayer.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.*
import org.junit.Test

class PreparedHlsTrackSelectionTest {
    private val manifest = Format.Builder()
        .setId("0")
        .setContainerMimeType(MimeTypes.APPLICATION_M3U8)
        .setPeakBitrate(406000)
        .setWidth(426)
        .setHeight(240)
        .build()

    @Test
    fun `derived sample format still identifies the preparation variant`() {
        val exposed = manifest.buildUpon()
            .setSampleMimeType(MimeTypes.VIDEO_H264)
            .setCodecs("avc1.64002A")
            .build()
        assertTrue(PreparedHlsTrackSelection.matchesVariant(manifest, exposed))
    }

    @Test
    fun `different or unidentified variants are not matched`() {
        assertFalse(PreparedHlsTrackSelection.matchesVariant(manifest,
            manifest.buildUpon().setId("1").build()))
        assertFalse(PreparedHlsTrackSelection.matchesVariant(manifest,
            manifest.buildUpon().setPeakBitrate(1328000).build()))
        assertFalse(PreparedHlsTrackSelection.matchesVariant(manifest,
            manifest.buildUpon().setWidth(854).build()))
        val anonymous = manifest.buildUpon().setId(null).build()
        assertFalse(PreparedHlsTrackSelection.matchesVariant(anonymous, anonymous))
    }
}
