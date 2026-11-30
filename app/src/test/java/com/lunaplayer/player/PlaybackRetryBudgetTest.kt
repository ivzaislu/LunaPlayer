package com.lunaplayer.player

import org.junit.Assert.*
import org.junit.Test

class PlaybackRetryBudgetTest {
    @Test
    fun `same item and short ready periods do not renew retries`() {
        val budget = PlaybackRetryBudget()
        budget.enter("episode")
        repeat(3) { i ->
            assertTrue(budget.tryAcquire())
            budget.enter("episode")
            budget.onPlaying(true, i * 10000L)
            budget.onPlaying(false, i * 10000L + 1000)
        }
        assertFalse(budget.tryAcquire())
        assertEquals(3, budget.attempts)
    }

    @Test
    fun `stable playback renews retries but paused time does not`() {
        val budget = PlaybackRetryBudget()
        budget.enter("episode")
        repeat(3) { assertTrue(budget.tryAcquire()) }
        budget.onPlaying(false, 60000L)
        assertFalse(budget.tryAcquire())
        budget.onPlaying(true, 70000L)
        budget.onPlaying(true, 99999L)
        assertEquals(3, budget.attempts)
        budget.onPlaying(true, 100000L)
        assertEquals(0, budget.attempts)
        assertTrue(budget.tryAcquire())
    }

    @Test
    fun `different UUID or explicit new playlist renews retries`() {
        val budget = PlaybackRetryBudget()
        budget.enter("a")
        repeat(3) { assertTrue(budget.tryAcquire()) }
        assertFalse(budget.tryAcquire())
        budget.enter("b")
        assertTrue(budget.tryAcquire())
        budget.reset()
        budget.enter("b")
        assertEquals(0, budget.attempts)
    }
}
