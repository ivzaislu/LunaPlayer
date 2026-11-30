package com.lunaplayer.logic

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JustPlusSegmentsTest {
    @Test
    fun `opening segments keep their length when duration differs`() {
        val timeline = JustPlusSegments.parse("""{"duration_ms":100000,"skip":[{"start":10.5,"end":20}],"ad":[{"start":0,"end":4}]}""")
        assertEquals(100000L, timeline.referenceDurationMs)
        assertEquals(JustPlusSegments.Segment(10500, 20000, JustPlusSegments.Kind.SKIP),
            timeline.active(15000, 200000))
        assertEquals(JustPlusSegments.Kind.AD, timeline.active(0, 200000)?.kind)
        assertNull(timeline.active(20000, 200000))
    }

    @Test
    fun `extra duration moves terminal credits without stretching them`() {
        val timeline = JustPlusSegments.parse("""{"duration_ms":100000,"skip":[{"start":90,"end":100}]}""")
        assertEquals(JustPlusSegments.Segment(95000, 105000, JustPlusSegments.Kind.CREDITS),
            timeline.active(96000, 105000))
        assertNull(timeline.active(92000, 105000))
    }

    @Test
    fun `implausible long segment is rejected and commercial recognized`() {
        val timeline = JustPlusSegments.parse("""[{"start":5,"end":60},{"type":"commercial","start":65,"end":70}]""")
        assertNull(timeline.active(10000, 100000))
        assertEquals(JustPlusSegments.Kind.AD, timeline.active(66000, 100000)?.kind)
    }

    @Test
    fun `auto skip does not repeat after undo within the same item`() {
        val state = SegmentSkipState()
        val segment = JustPlusSegments.Segment(10000, 20000, JustPlusSegments.Kind.INTRO)
        state.enter("first")
        assertTrue(state.canAutoSkip(segment))
        state.markSkipped(segment)
        state.enter("first")
        assertFalse(state.canAutoSkip(segment))
        state.enter("second")
        assertTrue(state.canAutoSkip(segment))
        state.markSkipped(segment)
        state.reset()
        assertTrue(state.canAutoSkip(segment))
    }

    @Test
    fun `typed array preserves kinds and ignores post credits`() {
        val timeline = JustPlusSegments.parse("""[
            {"type":"recap","start":0,"end":5},
            {"type":"intro","start":5,"end":15},
            {"type":"credits","start":90,"end":95},
            {"type":"post-credits","start":95,"end":100}
        ]""")
        assertEquals(JustPlusSegments.Kind.RECAP, timeline.active(0, 100000)?.kind)
        assertEquals(JustPlusSegments.Kind.INTRO, timeline.active(5000, 100000)?.kind)
        assertEquals(JustPlusSegments.Kind.CREDITS, timeline.active(91000, 100000)?.kind)
        assertNull(timeline.active(95000, 100000))
        assertNull(timeline.active(100000, 100000))
    }

    @Test
    fun `invalid ranges are ignored and end is clamped`() {
        val timeline = JustPlusSegments.parse("""[null,{"start":-2,"end":10},{"start":10,"end":10},{"start":20,"end":10},{"start":"bad","end":9},{"start":90,"end":120}]""")
        assertEquals(1, timeline.segments.size)
        assertEquals(100000L, timeline.active(95000, 100000)?.endMs)
        assertNull(timeline.active(95000, 0))
        assertTrue(JustPlusSegments.parse("broken").segments.isEmpty())
        assertTrue(JustPlusSegments.parse(null).segments.isEmpty())
    }

    @Test
    fun `only short segments near end are treated as watched credits`() {
        val timeline = JustPlusSegments.parse("""{"duration_ms":100000,"skip":[{"start":10,"end":20},{"start":90,"end":100}]}""")
        assertFalse(timeline.watchedPosition(85000, 100000))
        assertTrue(timeline.watchedPosition(90000, 100000))
        assertEquals(JustPlusSegments.Kind.CREDITS, timeline.active(90000, 100000)?.kind)
        val tooLong = JustPlusSegments.parse("""[{"type":"credits","start":60,"end":100}]""")
        assertFalse(tooLong.watchedPosition(70000, 100000))
        val ad = JustPlusSegments.parse("""{"ad":[{"start":90,"end":100}]}""")
        assertFalse(ad.watchedPosition(90000, 100000))
        assertTrue(ad.watchedPosition(95000, 100000))
    }

    @Test
    fun `timeline classification agrees with skip action without guessing opening type`() {
        val opening = JustPlusSegments.Segment(5000, 15000, JustPlusSegments.Kind.SKIP)
        val ending = JustPlusSegments.Segment(90000, 100000, JustPlusSegments.Kind.SKIP)
        assertEquals(JustPlusSegments.Kind.SKIP, JustPlusSegments.displayKind(opening, 100000))
        assertEquals(JustPlusSegments.Kind.CREDITS, JustPlusSegments.displayKind(ending, 100000))
        assertEquals(JustPlusSegments.Kind.AD,
            JustPlusSegments.displayKind(ending.copy(kind = JustPlusSegments.Kind.AD), 100000))
    }
}
