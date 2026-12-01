package com.lunaplayer.ui.controller

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsWarmupPolicyTest {
    @Test
    fun `normal playback qualifies`() {
        assertTrue(SettingsWarmupPolicy.stable(2000L, 48, 0, 2000L, 1f))
        assertTrue(SettingsWarmupPolicy.stable(2000L, 24, 0, 1000L, 0.5f))
    }

    @Test
    fun `initial frozen frame dropped frames and seeks do not qualify`() {
        assertFalse(SettingsWarmupPolicy.stable(2000L, 1, 0, 2000L, 1f))
        assertFalse(SettingsWarmupPolicy.stable(2000L, 48, 1, 2000L, 1f))
        assertFalse(SettingsWarmupPolicy.stable(2000L, 48, 0, 0L, 1f))
        assertFalse(SettingsWarmupPolicy.stable(2000L, 48, 0, 6000L, 1f))
    }
}
