package com.lunaplayer.logic

import android.net.Uri
import com.lunaplayer.model.MediaItem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaylistNavigationLogicTest {
    private fun item(id: String, group: String? = null) =
        MediaItem(uri = Uri.parse("https://example.org/shared"), group = group, uuid = id)

    private val source get() = listOf(item("a", "News"), item("b", "Movies"), item("c", "News"), item("d"))

    @Test
    fun `group filter preserves absolute indices and duplicate URI identity`() {
        val indexed = PlaylistNavigationLogic.indexItems(source)
        val state = PlaylistNavigationLogic.initialState(indexed, 2)
        assertEquals(listOf("News", "Movies"), state.availableGroups)
        assertEquals("News", state.groupName)
        assertEquals(listOf("a", "c"), state.items.map { it.uuid })
        assertEquals(listOf(0, 2), state.items.map { it.absoluteIndex })
        assertEquals(indexed, PlaylistNavigationLogic.selectGroup(state, indexed, null).items)
    }

    @Test
    fun `invalid start or ungrouped start shows all items`() {
        val indexed = PlaylistNavigationLogic.indexItems(source)
        for (start in listOf(-1, 3, 10)) {
            val state = PlaylistNavigationLogic.initialState(indexed, start)
            assertNull(state.groupName)
            assertEquals(indexed, state.items)
        }
        assertTrue(PlaylistNavigationLogic.initialState(emptyList(), 0).items.isEmpty())
    }

    @Test
    fun `group navigation wraps through all groups`() {
        val indexed = PlaylistNavigationLogic.indexItems(source)
        val state = PlaylistNavigationLogic.initialState(indexed, 0)
        assertNull(PlaylistNavigationLogic.cycleGroup(state, -1))
        assertEquals("Movies", PlaylistNavigationLogic.cycleGroup(state, 1))
        val movies = PlaylistNavigationLogic.selectGroup(state, indexed, "Movies")
        assertNull(PlaylistNavigationLogic.cycleGroup(movies, 1))
        assertEquals("Movies", PlaylistNavigationLogic.cycleGroup(state, -2))
    }

    @Test
    fun `relative item requires current UUID in selected group`() {
        val state = PlaylistNavigationLogic.initialState(PlaylistNavigationLogic.indexItems(source), 0)
        assertEquals("c", PlaylistNavigationLogic.relativeItem(state.items, "a", -1)?.uuid)
        assertEquals("a", PlaylistNavigationLogic.relativeItem(state.items, "c", 1)?.uuid)
        assertNull(PlaylistNavigationLogic.relativeItem(state.items, "b", 1))
        assertNull(PlaylistNavigationLogic.relativeItem(emptyList(), "a", 1))
    }

    @Test
    fun `zap preserves preview priority and first-row fallback semantics`() {
        val items = PlaylistNavigationLogic.indexItems(source)
        assertEquals("c", PlaylistNavigationLogic.zapTarget(items, "b", 1)?.uuid)
        assertEquals("b", PlaylistNavigationLogic.zapTarget(items, "missing", 1)?.uuid)
        assertEquals("d", PlaylistNavigationLogic.zapTarget(items, null, -1)?.uuid)
        assertNull(PlaylistNavigationLogic.zapTarget(emptyList(), null, 1))
    }

    @Test
    fun `large offsets are safe and playing item validates UUID`() {
        val items = PlaylistNavigationLogic.indexItems(source)
        assertEquals("d", PlaylistNavigationLogic.relativeItem(items, "a", -5)?.uuid)
        assertEquals("a", PlaylistNavigationLogic.relativeItem(items, "a", Int.MIN_VALUE)?.uuid)
        assertEquals("c", PlaylistNavigationLogic.playingItem(items, "c", 0)?.uuid)
        assertEquals("b", PlaylistNavigationLogic.playingItem(items, "b", 1)?.uuid)
        assertNull(PlaylistNavigationLogic.playingItem(items, "missing", 0))
    }

    @Test
    fun `already indexed items are reused and wrong indices are repaired`() {
        val first = item("a")
        val second = item("b").copy(absoluteIndex = 1)
        val third = item("c").copy(absoluteIndex = 9)
        val indexed = PlaylistNavigationLogic.indexItems(listOf(first, second, third))
        assertSame(first, indexed[0])
        assertSame(second, indexed[1])
        assertEquals(2, indexed[2].absoluteIndex)
        assertEquals(third.uuid, indexed[2].uuid)
        assertNotSame(third, indexed[2])
    }
}
