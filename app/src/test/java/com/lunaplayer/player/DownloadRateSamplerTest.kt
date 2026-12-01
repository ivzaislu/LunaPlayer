package com.lunaplayer.player

import org.junit.Assert.*
import org.junit.Test

class DownloadRateSamplerTest {
    @Test
    fun `reports measured bytes per second and expires old samples`() {
        val rate = DownloadRateSampler()
        assertNull(rate.recent(0))
        rate.sample(1000, 500, 1_000_000)
        assertEquals(2_000_000L, rate.recent(1000))
        rate.sample(2000, 1000, 1_000_000)
        assertEquals(1_500_000L, rate.recent(2000))
        rate.sample(3000, 0, 500)
        assertNull(rate.recent(7001))
        rate.sample(8000, 1000, 500_000)
        assertEquals(500_000L, rate.recent(8000))
        rate.reset()
        assertNull(rate.recent(8000))
    }
}
