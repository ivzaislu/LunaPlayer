package com.lunaplayer.ui.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlsAutoHideDeadlineTest {
    @Test
    fun `repeated input extends deadline from latest key press`() {
        val deadline = ControlsAutoHideDeadline()
        assertNull(deadline.remaining(100L))
        deadline.reset(100L)
        assertEquals(5000L, deadline.remaining(100L))
        deadline.reset(4100L)
        assertEquals(4000L, deadline.remaining(5100L))
        assertEquals(1L, deadline.remaining(9099L))
        assertEquals(0L, deadline.remaining(9100L))
        assertEquals(0L, deadline.remaining(9200L))
    }

    @Test
    fun `stop clears pending expiration and reset starts a new timer`() {
        val deadline = ControlsAutoHideDeadline()
        deadline.reset(100L)
        deadline.clear()
        assertNull(deadline.remaining(5100L))
        deadline.reset(6000L)
        assertEquals(5000L, deadline.remaining(6000L))
    }

    @Test
    fun `custom timeout and manual mode replace previous deadline`() {
        val deadline = ControlsAutoHideDeadline()
        deadline.reset(100L, 30000L)
        assertEquals(30000L, deadline.remaining(100L))
        deadline.reset(200L, 0L)
        assertNull(deadline.remaining(30200L))
        deadline.reset(500L, 3000L)
        assertEquals(3000L, deadline.remaining(500L))
        assertEquals(0L, deadline.remaining(3500L))
    }
}
