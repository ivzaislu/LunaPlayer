package com.lunaplayer.player

import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import org.junit.Assert.assertEquals
import org.junit.Test

class HlsKeyframePolicyTest {
    private val otherFlags = DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS or
        DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM
    private val original = otherFlags or DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
        DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

    @Test
    fun `JustPlus HLS disables both optional H264 workarounds and preserves other flags`() {
        assertEquals(otherFlags, HlsKeyframePolicy.flags(original, true))
        assertEquals(otherFlags, HlsKeyframePolicy.flags(otherFlags, true))
        assertEquals(0, HlsKeyframePolicy.flags(0, true))
    }

    @Test
    fun `other HLS sources retain existing compatibility flags`() {
        assertEquals(original, HlsKeyframePolicy.flags(original, false))
    }
}
