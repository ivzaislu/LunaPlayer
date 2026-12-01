package com.lunaplayer.ui.controller

import org.junit.Assert.*
import org.junit.Test

class PreparedSettingsValueTest {
    @Test
    fun `ready shell is consumed only once`() {
        val slot = PreparedSettingsValue<Any>()
        val shell = Any()
        assertTrue(slot.offer(shell))
        assertSame(shell, slot.take())
        assertFalse(slot.isAccepting)
        assertNull(slot.take())
        assertFalse(slot.offer(Any()))
    }

    @Test
    fun `early open never waits and ignores a late shell`() {
        val slot = PreparedSettingsValue<String>()
        assertNull(slot.take())
        assertFalse(slot.offer("late"))
        assertNull(slot.take())
    }

    @Test
    fun `duplicate result cannot replace the prepared shell`() {
        val slot = PreparedSettingsValue<String>()
        assertTrue(slot.offer("first"))
        assertFalse(slot.offer("second"))
        assertEquals("first", slot.take())
    }
}
