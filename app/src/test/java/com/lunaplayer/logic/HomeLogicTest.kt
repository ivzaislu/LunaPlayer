package com.lunaplayer.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.lunaplayer.model.HistoryEntry

// defaultPlaylistName разбирает ссылку через android.net.Uri - нужен Robolectric
@RunWith(RobolectricTestRunner::class)
class HomeLogicTest {

    @Test
    fun `home grid adapts to width and font scale while folders stay lists`() {
        assertEquals(1, HomeLogic.homeColumns(599, true, 1f))
        assertEquals(2, HomeLogic.homeColumns(600, true, 1f))
        assertEquals(2, HomeLogic.homeColumns(899, true, 1f))
        assertEquals(3, HomeLogic.homeColumns(900, true, 1f))
        assertEquals(1, HomeLogic.homeColumns(1000, false, 1f))
        assertEquals(1, HomeLogic.homeColumns(1000, true, 1.5f))
    }

    private fun entry(source: String, uri: String, time: Long) =
        HistoryEntry(HistoryEntry.KIND_FOLDER, source, source, uri, uri, 1000, 2000, time)

    @Test
    fun `next episode of the same folder replaces the entry and moves it up`() {
        val history = listOf(entry("/a", "/a/e1.mkv", 2), entry("/b", "/b/x.mkv", 1))
        val updated = HomeLogic.upsertHistory(history, entry("/b", "/b/y.mkv", 3))
        assertEquals(listOf("/b/y.mkv", "/a/e1.mkv"), updated.map { it.uri })
    }

    @Test
    fun `history is limited`() {
        val history = (1..5).map { entry("/d$it", "/d$it/v.mkv", it.toLong()) }
        assertEquals(3, HomeLogic.upsertHistory(history, entry("/new", "/new/v.mkv", 9), max = 3).size)
    }

    @Test
    fun `progress label`() {
        assertEquals("41:20 / 1:52:00", HomeLogic.progressLabel(2_480_000, 6_720_000))
        assertEquals("0:05", HomeLogic.progressLabel(5_000, 0))
        assertEquals("", HomeLogic.progressLabel(0, 6_720_000))
    }

    @Test
    fun `default playlist name is the host or the file name`() {
        assertEquals("iptv.example.com", HomeLogic.defaultPlaylistName("http://iptv.example.com/get.php?u=1"))
        assertEquals("tv.m3u", HomeLogic.defaultPlaylistName("file:///storage/emulated/0/tv.m3u"))
    }

    @Test
    fun `dlna source keeps the server and the folder`() {
        val source = HomeLogic.dlnaSource("http://192.168.1.10:8200/rootDesc.xml", "64$1")
        assertEquals("http://192.168.1.10:8200/rootDesc.xml" to "64$1", HomeLogic.parseDlnaSource(source))
        assertEquals(null, HomeLogic.parseDlnaSource("http://only-location"))
    }
    @Test
    fun `watch progress is bounded and requires known duration`() {
        assertEquals(250, HomeLogic.watchProgress(250L, 1000L))
        assertEquals(1000, HomeLogic.watchProgress(1200L, 1000L))
        assertEquals(null, HomeLogic.watchProgress(100L, 0L))
        assertEquals(null, HomeLogic.watchProgress(0L, 1000L))
        assertEquals(null, HomeLogic.watchProgress(-1L, 1000L))
        assertEquals(500, HomeLogic.watchProgress(Long.MAX_VALUE / 2 + 1, Long.MAX_VALUE))
    }
}
