package com.lunaplayer.model

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class JustPlusReportSessionTest {
    private val items = listOf(
        MediaItem(Uri.parse("https://example.com/same"), uuid = "first"),
        MediaItem(Uri.parse("https://example.com/same"), uuid = "second"),
        MediaItem(Uri.parse("https://example.com/third"), uuid = "third")
    )
    private val context get() = RuntimeEnvironment.getApplication()
    private fun session(start: Int = 0) = JustPlusReportSession(
        JustPlusPlaylist(items, start, false, null, 0)
    )

    @Suppress("DEPRECATION")
    private fun history(report: Intent): List<Bundle> =
        report.getParcelableArrayExtra("history")!!.map { it as Bundle }

    @Test
    fun `playlist progress is read only and uses UUID not URL`() {
        val s = session()
        assertTrue(s.knownProgressPercent().isEmpty())
        s.record("first", null, 25000, 100000, true, 1)
        s.leave("first", 25000, false, 2)
        s.record("second", null, 5000, -1, true, 3)
        assertEquals(mapOf("first" to 25), s.knownProgressPercent())
        assertArrayEquals(longArrayOf(25000, 5000, -1), s.report(context, "interval").getLongArrayExtra("positions_ms"))
        s.record("second", null, 100000, 100000, true, 4)
        assertEquals(mapOf("first" to 25, "second" to 100), s.knownProgressPercent())
    }

    @Test
    fun `playlist percentage bounds and unknown values`() {
        assertNull(JustPlusReportSession.progressPercent(-1, 1000))
        assertNull(JustPlusReportSession.progressPercent(0, -1))
        assertNull(JustPlusReportSession.progressPercent(0, 0))
        assertEquals(0, JustPlusReportSession.progressPercent(0, 1000))
        assertEquals(50, JustPlusReportSession.progressPercent(500, 1000))
        assertEquals(100, JustPlusReportSession.progressPercent(Long.MAX_VALUE, 1000))
    }

    @Test
    fun `automatic transition completes only the item actually played`() {
        val s = session()
        s.record("first", null, 2000, 100000, true, 10)
        s.leave("first", 99900, true, 20)
        s.record("second", null, 15234, 120000, true, 21)
        val r = s.report(context, "interval")
        assertEquals("com.luna.player.result", r.action)
        assertEquals("interval", r.getStringExtra("end_by"))
        assertEquals(1, r.getIntExtra("index", -1))
        assertEquals(15, r.getIntExtra("position_sec", -1))
        assertEquals(15234L, r.getLongExtra("position_ms", -1))
        assertEquals(120, r.getIntExtra("duration_sec", -1))
        assertArrayEquals(intArrayOf(100, 15, -1), r.getIntArrayExtra("positions_sec"))
        assertArrayEquals(longArrayOf(100000, 15234, -1), r.getLongArrayExtra("positions_ms"))
        assertEquals(listOf(0, 1), history(r).map { it.getInt("index") })
        assertEquals(listOf(100, 120), history(r).map { it.getInt("duration_sec") })
        assertEquals(10L, history(r)[0].getLong("started_at"))
        assertEquals(20L, history(r)[0].getLong("ended_at"))
    }

    @Test
    fun `manual jump leaves skipped item untouched and revisit adds history`() {
        val s = session()
        s.record("first", null, 10000, 100000, true, 1)
        s.leave("first", 20000, false, 2)
        s.record("third", null, 5000, 90000, true, 3)
        s.leave("third", 7000, false, 4)
        s.record("first", "https://example.com/hd", 30000, 100000, true, 5)
        val r = s.report(context, "user", finish = true)
        assertEquals("user", r.getStringExtra("end_by"))
        assertEquals("https://example.com/hd", r.getStringExtra("uri"))
        assertArrayEquals(intArrayOf(30, -1, 7), r.getIntArrayExtra("positions_sec"))
        assertEquals(listOf(0, 2, 0), history(r).map { it.getInt("index") })
        assertEquals(listOf(20, 7, 30), history(r).map { it.getInt("position_sec") })
        // Закрытая сессия не меняется от поздних колбэков плеера.
        s.record("second", null, 99999, 100000, true, 6)
        assertArrayEquals(intArrayOf(30, -1, 7), s.report(context, "completion").getIntArrayExtra("positions_sec"))
    }

    @Test
    fun `no playback is cancelled and unknown duration uses protocol sentinels`() {
        val s = session(1)
        s.record("second", null, 50000, -1, false, 1)
        val cancelled = s.report(context, "user")
        assertEquals("cancelled", cancelled.getStringExtra("end_by"))
        assertArrayEquals(intArrayOf(-1, -1, -1), cancelled.getIntArrayExtra("positions_sec"))
        assertTrue(history(cancelled).isEmpty())
        s.record("second", null, 1000, -1, true, 2)
        val r = s.report(context, "user")
        assertEquals(0, r.getIntExtra("duration_sec", -1))
        assertEquals(-1, history(r).single().getInt("duration_sec"))
        assertArrayEquals(intArrayOf(-1, 1, -1), r.getIntArrayExtra("positions_sec"))
    }

    @Test
    fun `error clears after successful retry and refused request has empty arrays`() {
        val s = session()
        s.markError("Decoder failed")
        assertEquals("error", s.report(context, "user").getStringExtra("end_by"))
        s.record("first", null, 1000, 100000, true, 1)
        assertEquals("user", s.report(context, "user").getStringExtra("end_by"))
        val refused = JustPlusReportSession.refused("Bad index")
        assertEquals("com.luna.player.result", refused.action)
        assertEquals(-1, refused.getIntExtra("index", 0))
        assertEquals("error", refused.getStringExtra("end_by"))
        assertEquals("Bad index", refused.getStringExtra("error_message"))
        assertTrue(refused.getIntArrayExtra("positions_sec")!!.isEmpty())
        assertTrue(history(refused).isEmpty())
    }

    @Test
    fun `callback keeps caller extras and deduplicates unchanged snapshots`() {
        val action = "com.lunaplayer.TEST_REPORT"
        val received = mutableListOf<Intent>()
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) {
                received.add(intent)
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver,
            android.content.IntentFilter(action), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        val callback = android.app.PendingIntent.getBroadcast(context, 901,
            Intent(action).setPackage(context.packageName).putExtra("lampa_offset", 12),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE)
        try {
            val s = JustPlusReportSession(JustPlusPlaylist(items, 0, false, callback, 120000))
            s.record("first", null, 12345, 90000, true, 1)
            s.report(context, "interval")
            s.report(context, "interval")
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(1, received.size)
            assertEquals(action, received.single().action)
            assertEquals(12, received.single().getIntExtra("lampa_offset", -1))
            assertArrayEquals(intArrayOf(12, -1, -1), received.single().getIntArrayExtra("positions_sec"))
            assertTrue(s.needsFinalReport)
            s.report(context, "user", finish = true)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(s.isFinalized)
            assertFalse(s.needsFinalReport)
            assertEquals(2, received.size)

        } finally {
            callback.cancel()
            context.unregisterReceiver(receiver)
        }
    }

    @Test
    fun `switching stream updates voice and uri without opening a new visit`() {
        val s = session()
        s.record("first", "https://example.com/original", 20000, 100000, true, 1)
        s.updateVoice("first", "LostFilm")
        s.record("first", "https://example.com/dub", 20000, 100000, false, 2)
        s.record("first", "https://example.com/dub", 21000, 100000, true, 3)
        val r = s.report(context, "user")
        assertEquals("LostFilm", r.getStringExtra("voice_label"))
        assertEquals("https://example.com/dub", r.getStringExtra("uri"))
        assertEquals(1, history(r).size)
        assertArrayEquals(intArrayOf(21, -1, -1), r.getIntArrayExtra("positions_sec"))
    }

    @Test
    fun `history limit does not reset positions`() {
        val s = session()
        s.record("third", null, 1000, 90000, true, 1)
        s.leave("third", 2000, false, 2)
        repeat(501) { n ->
            s.record("first", null, n * 1000L, 1000000, true, n + 3L)
            s.leave("first", n * 1000L, false, n + 3L)
        }
        val r = s.report(context, "user")
        assertEquals(500, history(r).size)
        assertArrayEquals(intArrayOf(500, -1, 2), r.getIntArrayExtra("positions_sec"))
    }

    @Test
    fun `network interruption and retry retain one visit and original duration`() {
        val s = session()
        s.record("first", null, 42000, 100000, true, 10)
        s.record("first", null, 42000, -1, false, 11)
        val interrupted = s.report(context, "interval")
        assertArrayEquals(longArrayOf(42000, -1, -1), interrupted.getLongArrayExtra("positions_ms"))
        assertEquals(100000L, interrupted.getLongExtra("duration_ms", -1))
        s.record("first", null, 42000, 100000, true, 20)
        s.record("first", null, 45000, 100000, true, 23)
        val recovered = s.report(context, "user")
        assertEquals(1, history(recovered).size)
        assertEquals(10L, history(recovered).single().getLong("started_at"))
        assertArrayEquals(longArrayOf(45000, -1, -1), recovered.getLongArrayExtra("positions_ms"))
    }

    @Test
    fun `cancelled callback does not crash or discard local report`() {
        val callback = android.app.PendingIntent.getBroadcast(context, 902,
            Intent("com.lunaplayer.TEST_CANCELLED").setPackage(context.packageName),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE)
        callback.cancel()
        val s = JustPlusReportSession(JustPlusPlaylist(items, 0, false, callback, 120000))
        s.record("first", null, 42000, 100000, true, 10)
        val r = s.report(context, "interval")
        assertEquals(42000L, r.getLongExtra("position_ms", -1))
        assertEquals(1, history(r).size)
        s.record("first", null, 47000, 100000, true, 15)
        assertEquals(47000L, s.report(context, "user", finish = true).getLongExtra("position_ms", -1))
        assertTrue(s.isFinalized)
        assertTrue(s.needsFinalReport)
        assertEquals(47000L, s.report(context, "user", finish = true).getLongExtra("position_ms", -1))
        assertTrue(s.needsFinalReport)

    }

    @Test
    fun `final report without callback needs no further cleanup serialization`() {
        val s = session()
        assertFalse(s.isFinalized)
        assertTrue(s.needsFinalReport)
        s.record("first", null, 42000, 100000, true, 10)
        val r = s.report(context, "user", finish = true)
        assertEquals("com.luna.player.result", r.action)
        assertTrue(s.isFinalized)
        assertFalse(s.needsFinalReport)
        assertEquals(42000L, r.getLongExtra("position_ms", -1))
    }
}
