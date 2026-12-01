package com.lunaplayer.player

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HlsStartupPlaylistParserFactoryTest {
    @Test
    fun `manifest diagnostics preserve actual codec declarations and variant order`() {
        val factory = HlsStartupPlaylistParserFactory()
        val master = factory.createPlaylistParser().parse(
            Uri.parse("https://example.test/master.m3u8"),
            """#EXTM3U
                |#EXT-X-STREAM-INF:BANDWIDTH=406000,RESOLUTION=426x240
                |low.m3u8
                |#EXT-X-STREAM-INF:BANDWIDTH=1328000,RESOLUTION=854x480,CODECS="avc1.64002a,mp4a.40.2"
                |high.m3u8
                |""".trimMargin().byteInputStream()
        ) as HlsMultivariantPlaylist
        assertEquals(2, master.variants.size)
        assertTrue(master.variants[0].format.codecs.isNullOrBlank())
        assertEquals("avc1.64002a,mp4a.40.2", master.variants[1].format.codecs)
        assertFalse(master.hasIndependentSegments)
        val media = factory.createPlaylistParser(master, null).parse(
            Uri.parse("https://example.test/low.m3u8"),
            """#EXTM3U
                |#EXT-X-TARGETDURATION:6
                |#EXTINF:6,
                |segment0.ts
                |#EXTINF:6,
                |segment1.ts
                |#EXT-X-ENDLIST
                |""".trimMargin().byteInputStream()
        ) as HlsMediaPlaylist
        assertEquals(2, media.segments.size)
        assertEquals(6_000_000L, media.targetDurationUs)
        assertTrue(media.hasEndTag)
        assertFalse(media.hasIndependentSegments)
    }
}
