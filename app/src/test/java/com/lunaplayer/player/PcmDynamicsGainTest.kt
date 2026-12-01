package com.lunaplayer.player

import org.junit.Assert.*
import org.junit.Test

class PcmDynamicsGainTest {
    @Test
    fun `quiet audio is boosted and loud peaks are reduced`() {
        val gain = PcmDynamicsGain(48000)
        assertTrue(gain.gain(0.05f) > 1f)
        val loud = gain.gain(1f)
        assertTrue(loud < 1f)
        assertTrue(gain.sample(Short.MAX_VALUE, loud) < Short.MAX_VALUE)
        assertEquals(0, gain.sample(0, loud).toInt())
    }

    @Test
    fun `recovery is gradual and reset clears previous signal`() {
        val gain = PcmDynamicsGain(48000)
        val initial = gain.gain(1f)
        val firstQuiet = gain.gain(0.01f)
        assertTrue(firstQuiet >= initial)
        assertTrue(firstQuiet < 1f)
        repeat(48000) { gain.gain(0.01f) }
        assertTrue(gain.gain(0.01f) > 1f)
        gain.reset()
        assertTrue(gain.gain(0.01f) > 1f)
    }
}
