package com.lunaplayer.player

import androidx.media3.common.C
import org.junit.Assert.*
import org.junit.Test

class PlaybackRecoveryTest {
    @Test
    fun `VOD resumes at exact millisecond and same index`() {
        assertEquals(PlaybackRecovery.Target(4, 123456L, true),
            PlaybackRecovery.target(4, 123456L, false, true))
    }

    @Test
    fun `paused VOD stays paused after recovery`() {
        assertEquals(PlaybackRecovery.Target(4, 123456L, false),
            PlaybackRecovery.target(4, 123456L, false, false))
    }

    @Test
    fun `live recovery uses default live position without forcing play`() {
        assertEquals(PlaybackRecovery.Target(2, C.TIME_UNSET, false),
            PlaybackRecovery.target(2, 123456L, true, false))
        assertEquals(PlaybackRecovery.Target(2, C.TIME_UNSET, true),
            PlaybackRecovery.target(2, 123456L, true, true))
    }

    @Test
    fun `unknown VOD position starts at zero`() {
        assertEquals(0L, PlaybackRecovery.target(0, C.TIME_UNSET, false, true).positionMs)
    }

    @Test
    fun `reload guard requires matching UUID and playlist change`() {
        assertTrue(PlaybackRecovery.isSameItemReload("a", "a", true))
        assertFalse(PlaybackRecovery.isSameItemReload("a", "b", true))
        assertFalse(PlaybackRecovery.isSameItemReload("a", "a", false))
        assertFalse(PlaybackRecovery.isSameItemReload(null, null, true))
        assertFalse(PlaybackRecovery.isSameItemReload("a", null, true))
    }
}
