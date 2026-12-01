package com.lunaplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsSampleTraceStateTest {
    @Test
    fun `traces preroll and the first samples at the resume position`() {
        val trace = HlsSampleTraceState(1_000_000L)
        assertEquals("firstKey", trace.observe(800_000L, true))
        assertEquals("initial", trace.observe(840_000L, false))
        assertEquals("initial", trace.observe(880_000L, false))
        assertEquals("initial", trace.observe(920_000L, false))
        assertNull(trace.observe(960_000L, false))
        assertEquals("firstAtOrAfter", trace.observe(1_000_000L, false))
        assertNull(trace.observe(1_040_000L, false))
        assertEquals("firstKeyAtOrAfter", trace.observe(1_080_000L, true))
        assertNull(trace.observe(1_120_000L, true))
        assertEquals(9, trace.count)
    }

    @Test
    fun `a keyframe at the requested position satisfies both milestones`() {
        val trace = HlsSampleTraceState(0L)
        assertEquals("firstKeyAtOrAfter", trace.observe(0L, true))
        repeat(3) { assertEquals("initial", trace.observe(40_000L * (it + 1), false)) }
        assertNull(trace.observe(160_000L, true))
    }
}
