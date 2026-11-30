package com.lunaplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class BufferStatsTest {
    @Test fun `fixed fifty second scale without jumps`() {
        assertEquals(0, BufferStats.fillPercent(0, 50_000))
        assertEquals(10, BufferStats.fillPercent(5_000, 50_000))
        assertEquals(12, BufferStats.fillPercent(6_000, 50_000))
        assertEquals(96, BufferStats.fillPercent(48_000, 50_000))
        assertEquals(100, BufferStats.fillPercent(50_000, 50_000))
        assertEquals(100, BufferStats.fillPercent(52_000, 50_000))
    }

    @Test fun `short remaining episode can be fully buffered`() {
        assertEquals(50, BufferStats.fillPercent(5_000, 10_000))
        assertEquals(100, BufferStats.fillPercent(10_000, 10_000))
        assertEquals(0, BufferStats.fillPercent(-1, 50_000))
    }
}
