package com.lunaplayer.player

import org.junit.Assert.*
import org.junit.Test

class BufferStatsItemTest {
    @Test
    fun `loader ignores statistics from a different media item`() {
        val stats = BufferStats(aheadMs = 5000L, percent = 10, mediaId = "first")
        assertNull(stats.percentForItem("second", 5000L))
        assertNull(stats.percentForItem(null, 5000L))
        assertNull(stats.percentForItem("first", 3000L))
        assertNull(stats.percentForItem("first", 0L))
        assertEquals(10, stats.percentForItem("first", 5500L))
    }
}
