package com.lunaplayer.player

import org.junit.Assert.*
import org.junit.Test

class VideoFrameMonitorTest {
    @Test
    fun `sample separates rendered fps from input fps and dropped frames`() {
        val monitor = VideoFrameMonitor()
        assertNull(monitor.sample(0, 100, 4, 24f, 1f))
        assertNull(monitor.sample(1000, 109, 19, 24f, 1f))
        val r = monitor.sample(5000, 140, 84, 24f, 1f)!!
        assertEquals(40, r.rendered)
        assertEquals(80, r.dropped)
        assertEquals(8.0, r.renderedFps, 0.001)
        assertEquals(24.0, r.expectedFps!!, 0.001)
    }

    @Test
    fun `full speed and unknown fps remain distinguishable`() {
        val monitor = VideoFrameMonitor()
        monitor.sample(0, 0, 0, 24f, 1.25f)
        val report = monitor.sample(5000, 150, 0, 24f, 1.25f)!!
        assertEquals(30.0, report.renderedFps, 0.001)
        assertEquals(30.0, report.expectedFps!!, 0.001)
        assertNull(monitor.sample(10000, 250, 0, -1f, 1f)!!.expectedFps)
    }

    @Test
    fun `pause seek or counter reset never counts old frames as new`() {
        val monitor = VideoFrameMonitor()
        monitor.sample(0, 200, 30, 24f, 1f)
        assertNull(monitor.sample(5000, 1, 0, 24f, 1f))
        monitor.reset()
        assertNull(monitor.sample(100000, 10, 0, 24f, 1f))
        assertEquals(120, monitor.sample(105000, 130, 0, 24f, 1f)!!.rendered)
    }
}
