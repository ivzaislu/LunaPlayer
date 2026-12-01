package com.lunaplayer.ui

import androidx.recyclerview.widget.ListUpdateCallback
import com.lunaplayer.model.LibraryRow
import com.lunaplayer.model.LibraryRowType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HomeListDiffTest {
    private class Updates : ListUpdateCallback {
        var inserted = 0
        var removed = 0
        var moved = 0
        val changed = mutableListOf<Int>()
        override fun onInserted(position: Int, count: Int) { inserted += count }
        override fun onRemoved(position: Int, count: Int) { removed += count }
        override fun onMoved(fromPosition: Int, toPosition: Int) { moved++ }
        override fun onChanged(position: Int, count: Int, payload: Any?) {
            changed.addAll(position until position + count)
        }
    }

    private val header = LibraryRow(LibraryRowType.HEADER, "Network", "", "")
    private val source = LibraryRow(LibraryRowType.ADD_SMB, "Add SMB", "", "smb_add")
    private val search = LibraryRow(LibraryRowType.DLNA_SEARCH, "Searching", "", "dlna_search")

    @Test
    fun `unchanged home does not invalidate any rows`() {
        val rows = listOf(header, source, search)
        val updates = Updates()
        calculateHomeDiff(rows, rows.map { it.copy() }).dispatchUpdatesTo(updates)
        assertEquals(0, updates.inserted + updates.removed + updates.moved + updates.changed.size)
    }

    @Test
    fun `discovery completion rebinds search row only`() {
        val rows = listOf(header, source, search)
        val updates = Updates()
        calculateHomeDiff(rows, listOf(header, source, search.copy(title = "No servers")))
            .dispatchUpdatesTo(updates)
        assertEquals(listOf(2), updates.changed)
        assertEquals(0, updates.inserted + updates.removed + updates.moved)
    }

    @Test
    fun `discovered server is inserted without invalidating existing rows`() {
        val rows = listOf(header, source, search)
        val server = LibraryRow(LibraryRowType.DLNA_SERVER, "TV", "", "dlna_server:tv")
        val updates = Updates()
        calculateHomeDiff(rows, listOf(header, source, server, search)).dispatchUpdatesTo(updates)
        assertEquals(1, updates.inserted)
        assertEquals(0, updates.removed + updates.moved + updates.changed.size)
    }

    @Test
    fun `headers with empty paths remain distinct`() {
        val other = header.copy(title = "Devices")
        val diff = calculateHomeDiff(listOf(other, header), listOf(header))
        assertEquals(0, diff.convertOldPositionToNew(1))
        assertEquals(-1, diff.convertOldPositionToNew(0))
    }
}
