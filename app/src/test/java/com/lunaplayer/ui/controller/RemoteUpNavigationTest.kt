package com.lunaplayer.ui.controller

import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.ui.controller.RemoteUpNavigation.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteUpNavigationTest {
    private val sequence = RemoteUpNavigation()
    private val mode = SettingsRepository.UP_ACTION_CONTROLS

    @Test
    fun `first up shows controls second opens menu`() {
        assertEquals(Action.SHOW_CONTROLS, sequence.onUp(mode, false, false))
        assertEquals(Action.SHOW_MENU, sequence.onUp(mode, true, false))
        assertEquals(Action.NAVIGATE, sequence.onUp(mode, true, false))
    }

    @Test
    fun `holding up cannot open menu`() {
        assertEquals(Action.SHOW_CONTROLS, sequence.onUp(mode, false, false))
        repeat(5) { assertEquals(Action.CONSUME, sequence.onUp(mode, true, true)) }
        assertEquals(Action.SHOW_MENU, sequence.onUp(mode, true, false))
    }

    @Test
    fun `hidden controls or other key reset sequence`() {
        sequence.onUp(mode, false, false)
        assertEquals(Action.SHOW_CONTROLS, sequence.onUp(mode, false, false))
        sequence.reset()
        assertEquals(Action.NAVIGATE, sequence.onUp(mode, true, false))
    }

    @Test
    fun `explicit choices and normal focus navigation are preserved`() {
        assertEquals(Action.SHOW_MENU, sequence.onUp(SettingsRepository.UP_ACTION_MENU, false, false))
        assertEquals(Action.CONSUME, sequence.onUp(SettingsRepository.UP_ACTION_NONE, false, false))
        assertEquals(Action.NAVIGATE, sequence.onUp(mode, true, false))
    }
}
