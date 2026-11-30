package com.lunaplayer.logic

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    fun `ARM only resolves an unambiguous exact TMDB season`() {
        val mappings = """[
            {"media":"TV","myanimelist":100,"themoviedb-season":1},
            {"media":"TV","myanimelist":200,"themoviedb-season":2},
            {"media":"MOVIE","myanimelist":300,"themoviedb-season":2},
            {"media":"TV","myanimelist":400,"thetvdb-season":3}
        ]"""
        assertEquals(200L, OnlineSegmentFinder.resolveMal(mappings, 2))
        assertNull(OnlineSegmentFinder.resolveMal(mappings, 3))
        assertNull(OnlineSegmentFinder.resolveMal("""[{"myanimelist":1,"themoviedb-season":1},{"myanimelist":2,"themoviedb-season":1}]""", 1))
        assertNull(OnlineSegmentFinder.resolveMal("""[{"myanimelist":1}]""", 1))
    }

    @Test
    fun `AniSkip picks matching cut and rejects unknown duration`() {
        val json = """{"results":[
            {"skipType":"op","episodeLength":100,"interval":{"startTime":10,"endTime":20}},
            {"skipType":"op","episodeLength":102,"interval":{"startTime":40,"endTime":50}},
            {"skipType":"ed","episodeLength":120,"interval":{"startTime":90,"endTime":99}},
            {"skipType":"recap","episodeLength":0,"interval":{"startTime":0,"endTime":4}}
        ]}"""
        val result = OnlineSegmentFinder.parseAniSkip(json, 100000L)
        assertEquals(listOf(OnlineSegmentFinder.Candidate(Source.ANISKIP, Segment(10000, 20000, Kind.INTRO))), result)
        assertEquals(1, OnlineSegmentFinder.vote(result).single().votes)
        assertEquals(listOf("op", "ed", "recap"), OnlineSegmentFinder.aniskipUrl(200, 2, 100000).queryParameterValues("types"))
    }

    @Test
    fun `anime lookup uses mapped season and shares cache and consensus`() = runBlocking {
        val urls = java.util.Collections.synchronizedList(mutableListOf<okhttp3.HttpUrl>())
        val finder = OnlineSegmentFinder(request = { url ->
            urls.add(url)
            when (url.host) {
                "arm.haglund.dev" -> """[{"media":"TV","myanimelist":200,"themoviedb-season":1}]"""
                "api.aniskip.com" -> if (url.queryParameter("episodeLength") == "0.0")
                    """{"results":[{"skipType":"op","episodeLength":100,"interval":{"startTime":10,"endTime":20}}]}"""
                    else """{"results":[]}"""
                "api.skipdb.tv" -> """{"segments":{"intro":{"start_ms":11000,"end_ms":21000}}}"""
                else -> "{}"
            }
        }, now = { 0L })
        val result = finder.find(key)
        assertEquals(2, result.single().votes)
        assertEquals(Segment(10000, 20000, Kind.INTRO), result.single().segment)
        assertEquals(listOf("skip-times", "200", "2"), urls.first { it.host == "api.aniskip.com" }.pathSegments.takeLast(3))
        assertEquals(6, urls.size)
        finder.find(key)
        assertEquals(6, urls.size)
    }

    @Test
    fun `fast result is offered manually before slow sources finish`() = runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val partials = mutableListOf<List<OnlineSegmentFinder.Match>>()
        val finder = OnlineSegmentFinder(request = { url ->
            if (url.host == "api.skipdb.tv") {
                """{"segments":{"intro":{"start_ms":10000,"end_ms":20000}}}"""
            } else {
                check(gate.await(3, java.util.concurrent.TimeUnit.SECONDS))
                if (url.host == "api.introdb.app")
                    """{"intro":{"start_sec":10,"end_sec":20}}"""
                else "{}"
            }
        }, now = { 0L })
        try {
            val result = finder.find(key) { partial ->
                partials.add(partial)
                if (partial.isNotEmpty()) gate.countDown()
            }
            assertTrue(partials.any { it.singleOrNull()?.votes == 1 })
            assertEquals(2, result.single().votes)
        } finally {
            gate.countDown()
        }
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
        assertEquals(4, calls.get())
        finder.find(key)
        assertEquals(4, calls.get())
        finder.find(key.copy(durationMs = 101000))
        assertEquals(8, calls.get())
        clock = 600001
        finder.find(key)
        assertEquals(12, calls.get())
    }

    @Test
    fun `cancelling lookup cancels its actual okhttp call`() = runBlocking {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val client = okhttp3.OkHttpClient.Builder().addInterceptor {
            entered.countDown()
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            throw java.io.IOException("test interceptor")
        }.build()
        val call = client.newCall(okhttp3.Request.Builder().url("https://example.invalid/").build())
        val job = launch(start = CoroutineStart.UNDISPATCHED) { OnlineSegmentFinder.fetchCall(call) }
        try {
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, java.util.concurrent.TimeUnit.SECONDS) })
            job.cancelAndJoin()
            assertTrue(call.isCanceled())
        } finally {
            job.cancel()
            release.countDown()
        }
    }
}
