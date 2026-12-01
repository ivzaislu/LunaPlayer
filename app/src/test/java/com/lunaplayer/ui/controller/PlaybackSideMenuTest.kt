package com.lunaplayer.ui.controller

import com.lunaplayer.model.MenuItem
import org.junit.Assert.*
import org.junit.Test

class PlaybackSideMenuTest {
    private val items = listOf(
        MenuItem("audio", "Audio"),
        MenuItem("speed", "Speed", isSelected = true),
        MenuItem("sound", "Sound")
    )

    @Test
    fun `explicit focus wins over selected item`() {
        assertEquals(2, PlaybackSideMenu.focusIndex(items, "sound"))
    }

    @Test
    fun `selected item wins when explicit focus is absent or invalid`() {
        assertEquals(1, PlaybackSideMenu.focusIndex(items, null))
        assertEquals(1, PlaybackSideMenu.focusIndex(items, "missing"))
    }

    @Test
    fun `first item is fallback and empty menu has no focus target`() {
        assertEquals(0, PlaybackSideMenu.focusIndex(listOf(items.first(), items.last()), null))
        assertNull(PlaybackSideMenu.focusIndex(emptyList(), null))
    }

    @Test
    fun `equal item from previous list is not accepted`() {
        val item = items.first()
        assertTrue(PlaybackSideMenu.isCurrentItem(items, item))
        assertFalse(PlaybackSideMenu.isCurrentItem(items, item.copy()))
        assertFalse(PlaybackSideMenu.isCurrentItem(emptyList(), item))
    }
}
