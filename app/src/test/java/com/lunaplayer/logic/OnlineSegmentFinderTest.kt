package com.lunaplayer.logic

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger
import com.lunaplayer.logic.OnlineSegmentFinder.Source
import com.lunaplayer.logic.JustPlusSegments.Kind
import com.lunaplayer.logic.JustPlusSegments.Segment

@RunWith(RobolectricTestRunner::class)
class OnlineSegmentFinderTest {
    private val key = requireNotNull(OnlineSegmentFinder.Key.create("tt1234567", "123", 1, 2, 100000L))

    @Test
    fun `IDs and episode numbering are validated and sent only as lookup metadata`() {
        assertNull(OnlineSegmentFinder.Key.create("bad", null, null, null, 100000))
        assertNull(OnlineSegmentFinder.Key.create("tt1234567", null, 1, null, 100000))
        assertEquals("123", OnlineSegmentFinder.url(Source.THEINTRODB, key).queryParameter("tmdb_id"))
        val url = OnlineSegmentFinder.url(Source.SKIPDB, key)
        assertEquals("2", url.queryParameter("episode"))
        assertEquals("100", url.queryParameter("duration"))
        assertEquals(setOf("imdb_id", "duration", "season", "episode"), url.queryParameterNames)
    }

    @Test
    fun `three sources normalize seconds and milliseconds and reject open ends`() {
        val a = OnlineSegmentFinder.parse(Source.SKIPDB,
            """{"segments":{"intro":{"start_ms":10000,"end_ms":20000}}}""", 100000)
        val b = OnlineSegmentFinder.parse(Source.INTRODB,
            """{"intro":{"start_sec":11,"end_sec":21}}""", 100000)
        val c = OnlineSegmentFinder.parse(Source.THEINTRODB,
            """{"credits":[{"start_ms":90000,"end_ms":null}],"intro":[{"start_ms":12000,"end_ms":22000}]}""", 100000)
        val result = OnlineSegmentFinder.vote(a + b + c)
        assertEquals(1, result.size)
        assertEquals(3, result.single().votes)
        assertEquals(Segment(10000, 20000, Kind.INTRO), result.single().segment)
    }

    @Test
    fun `conflicting answers and duplicate submissions are not consensus`() {
        val a = OnlineSegmentFinder.Candidate(Source.SKIPDB, Segment(10000, 20000, Kind.INTRO))
        val b = OnlineSegmentFinder.Candidate(Source.INTRODB, Segment(40000, 50000, Kind.INTRO))
        assertTrue(OnlineSegmentFinder.vote(listOf(a, b)).isEmpty())
        assertEquals(1, OnlineSegmentFinder.vote(listOf(a, a)).single().votes)
    }

    @Test
    fun `local segments take precedence and online fills gaps`() {
        val local = Segment(0, 10000, Kind.INTRO)
        val wrongIntro = OnlineSegmentFinder.Match(Segment(20000, 30000, Kind.INTRO), 2)
        val credits = OnlineSegmentFinder.Match(Segment(90000, 100000, Kind.CREDITS), 1)
        assertEquals(listOf(local, credits.segment),
            OnlineSegmentFinder.merge(listOf(local), listOf(wrongIntro, credits), 100000))
    }

    @Test
    fun `cache expires and keys include duration`() = runBlocking {
        var clock = 0L
        val calls = AtomicInteger()
        val finder = OnlineSegmentFinder(request = {
            calls.incrementAndGet()
            "{}"
        }, now = { clock })
        assertTrue(finder.find(key).isEmpty())
        assertEquals(3, calls.get())
        finder.find(key)
        assertEquals(3, calls.get())
        finder.find(key.copy(durationMs = 101000))
        assertEquals(6, calls.get())
        clock = 600001
        finder.find(key)
        assertEquals(9, calls.get())
    }
}
