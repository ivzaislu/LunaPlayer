package com.lunaplayer.ui.widget

import com.lunaplayer.logic.JustPlusSegments
import org.junit.Assert.*
import org.junit.Test

class SegmentMarkerStyleTest {
    @Test
    fun `each supported kind has a distinct color`() {
        val colors = JustPlusSegments.Kind.entries.map { SegmentMarkerStyle.color(it) }
        assertEquals(colors.size, colors.toSet().size)
    }

    @Test
    fun `span uses the same normalized positions as the timeline`() {
        val segment = JustPlusSegments.Segment(10000L, 20000L, JustPlusSegments.Kind.INTRO)
        val span = SegmentMarkerStyle.span(segment, 100000L)!!
        assertEquals(0.1f, span.start, 0.0001f)
        assertEquals(0.2f, span.end, 0.0001f)
        assertEquals(0xFF63C8ED.toInt(), span.color)
    }

    @Test
    fun `invalid ranges are ignored and bounds are clipped`() {
        val segment = JustPlusSegments.Segment(-500L, 1200L, JustPlusSegments.Kind.SKIP)
        assertNull(SegmentMarkerStyle.span(segment, 0L))
        val span = SegmentMarkerStyle.span(segment, 1000L)!!
        assertEquals(0f, span.start, 0.0001f)
        assertEquals(1f, span.end, 0.0001f)
        assertNull(SegmentMarkerStyle.span(segment.copy(startMs = 1100L), 1000L))
    }

    @Test
    fun `untyped end credits use the credits color`() {
        val segment = JustPlusSegments.Segment(90000L, 100000L, JustPlusSegments.Kind.SKIP)
        assertEquals(SegmentMarkerStyle.color(JustPlusSegments.Kind.CREDITS),
            SegmentMarkerStyle.span(segment, 100000L)!!.color)
    }
}
