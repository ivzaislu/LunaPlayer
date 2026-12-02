package com.lunaplayer.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteSeekLogicTest {
    @Test
    fun `default adaptive seek preserves old curve`() {
        val duration = 7_200_000L
        assertEquals(4_500L, RemoteSeekLogic.stepMs(duration, true, 15, true, 0))
        assertEquals(9_000L, RemoteSeekLogic.stepMs(duration, true, 15, true, 5))
        assertEquals(18_000L, RemoteSeekLogic.stepMs(duration, true, 15, true, 15))
        assertEquals(36_000L, RemoteSeekLogic.stepMs(duration, true, 15, true, 30))
        assertEquals(60_000L, RemoteSeekLogic.stepMs(duration, true, 15, true, 50))
        assertEquals(500L, RemoteSeekLogic.stepMs(1000L, true, 15, true, 0))
    }

    @Test
    fun `fixed step and acceleration are independent`() {
        assertEquals(5_000L, RemoteSeekLogic.stepMs(7_200_000L, false, 5, false, 50))
        assertEquals(30_000L, RemoteSeekLogic.stepMs(1_000L, false, 30, true, 0))
        assertEquals(60_000L, RemoteSeekLogic.stepMs(1_000L, false, 30, true, 5))
        assertEquals(4_500L, RemoteSeekLogic.stepMs(7_200_000L, true, 15, false, 50))
    }
}
