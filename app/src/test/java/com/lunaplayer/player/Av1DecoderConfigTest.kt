package com.lunaplayer.player

import org.junit.Assert.*
import org.junit.Test

class Av1DecoderConfigTest {
    @Test
    fun `default preserves Media3 decoder settings`() {
        assertEquals(Av1DecoderConfig(0, 2, 4, 4), Av1DecoderConfig.forMode(false, 8))
    }

    @Test
    fun `experimental mode increases frame parallelism with bounded buffers`() {
        assertEquals(Av1DecoderConfig(8, 4, 6, 6), Av1DecoderConfig.forMode(true, 8))
        assertEquals(Av1DecoderConfig(8, 4, 6, 6), Av1DecoderConfig.forMode(true, 32))
        assertEquals(Av1DecoderConfig(4, 4, 6, 6), Av1DecoderConfig.forMode(true, 4))
    }

    @Test
    fun `small CPU keeps the standard mode`() {
        assertEquals(Av1DecoderConfig(0, 2, 4, 4), Av1DecoderConfig.forMode(true, 2))
    }
}
