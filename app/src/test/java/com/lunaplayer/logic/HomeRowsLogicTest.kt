package com.lunaplayer.logic

import com.lunaplayer.R
import com.lunaplayer.model.HistoryEntry
import com.lunaplayer.model.LibraryRowType
import com.lunaplayer.model.SavedPlaylist
import com.lunaplayer.model.SmbServer
import com.lunaplayer.utils.StorageRoot
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HomeRowsLogicTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun history(index: Int) = HistoryEntry(
        HistoryEntry.KIND_FOLDER, "/folder$index", "Folder $index", "Video $index",
        "file:///folder$index/video.mkv", 2000L, 4000L, index.toLong()
    )

    @Test
    fun `empty home retains add actions and access request`() {
        val rows = HomeRowsLogic.build(context, emptyList(), false, emptyList(),
            false, emptyList(), emptyList(), emptyList(), false)
        assertEquals(listOf(LibraryRowType.HEADER, LibraryRowType.ADD_PLAYLIST,
            LibraryRowType.HEADER, LibraryRowType.ACCESS, LibraryRowType.HEADER,
            LibraryRowType.ADD_SMB, LibraryRowType.DLNA_SEARCH), rows.map { it.type })
        assertEquals(context.getString(R.string.home_dlna_not_found), rows.last().title)
    }

    @Test
    fun `history preview and expansion preserve entry keys and order`() {
        val entries = (1..5).map { history(it) }
        fun rows(expanded: Boolean) = HomeRowsLogic.build(context, entries, expanded,
            emptyList(), true, emptyList(), emptyList(), emptyList(), false)
        val preview = rows(false)
        val expanded = rows(true)
        assertEquals(entries.take(3).map { it.key },
            preview.filter { it.type == LibraryRowType.HISTORY }.map { it.path })
        assertEquals(entries.map { it.key },
            expanded.filter { it.type == LibraryRowType.HISTORY }.map { it.path })
        assertEquals(entries.first(), preview.first { it.type == LibraryRowType.HISTORY }.data)
        assertEquals("Folder 1 · 0:02 / 0:04", preview.first { it.type == LibraryRowType.HISTORY }.details)
        assertEquals("history_toggle", preview.first { it.type == LibraryRowType.HISTORY_TOGGLE }.path)
        assertEquals(context.getString(R.string.home_history_collapse),
            expanded.first { it.type == LibraryRowType.HISTORY_TOGGLE }.title)
    }

    @Test
    fun `source rows keep existing identities and relative ordering`() {
        val playlist = SavedPlaylist("p", "IPTV", "https://example.org/list.m3u")
        val smb = SmbServer("s", "NAS", "smb://nas/share")
        val dlna = DlnaServer("Server", "http://example.org/description", "http://example.org/control")
        val storage = StorageRoot("USB", "/storage/usb")
        val rows = HomeRowsLogic.build(context, emptyList(), false, listOf(playlist), true,
            listOf(storage), listOf(smb), listOf(dlna), false)
        assertEquals(listOf("playlist:p", "playlist_add", "/storage/usb", "smb_server:s",
            "smb_add", "dlna_server:http://example.org/control", "dlna_search"),
            rows.filter { it.type != LibraryRowType.HEADER }.map { it.path })
        assertEquals(playlist, rows.first { it.type == LibraryRowType.SAVED_PLAYLIST }.data)
        assertEquals(smb, rows.first { it.type == LibraryRowType.SMB_SERVER }.data)
        assertEquals(dlna, rows.first { it.type == LibraryRowType.DLNA_SERVER }.data)
        assertFalse(rows.any { it.type == LibraryRowType.ACCESS })
        assertEquals(context.getString(R.string.home_dlna_search_again), rows.last().title)
    }

    @Test
    fun `search status takes priority even when servers are already present`() {
        val server = DlnaServer("Server", "http://example.org/description", "http://example.org/control")
        val rows = HomeRowsLogic.build(context, emptyList(), false, emptyList(), true,
            emptyList(), emptyList(), listOf(server), true)
        assertEquals(context.getString(R.string.home_dlna_searching), rows.last().title)
        assertTrue(rows.any { it.type == LibraryRowType.DLNA_SERVER })
    }

    @Test
    fun `initial snapshot is reusable only for unchanged collapsed searching state`() {
        assertTrue(HomeRowsLogic.canReuseInitialRows(true, true, false, emptyList(), true))
        assertTrue(HomeRowsLogic.canReuseInitialRows(false, false, false, emptyList(), true))
        assertFalse(HomeRowsLogic.canReuseInitialRows(null, true, false, emptyList(), true))
        assertFalse(HomeRowsLogic.canReuseInitialRows(true, false, false, emptyList(), true))
        assertFalse(HomeRowsLogic.canReuseInitialRows(true, true, true, emptyList(), true))
        assertFalse(HomeRowsLogic.canReuseInitialRows(true, true, false, emptyList(), false))
    }

    @Test
    fun `discovered servers invalidate the initial empty search snapshot`() {
        val server = DlnaServer("Server", "http://example.org/description", "http://example.org/control")
        assertFalse(HomeRowsLogic.canReuseInitialRows(true, true, false, listOf(server), true))
    }
}
