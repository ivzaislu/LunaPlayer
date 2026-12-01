package com.lunaplayer.utils

import org.junit.Assert.*
import org.junit.Test

class PlayerStartupPolicyTest {
    @Test
    fun `first actual launch prepares in parallel and repeats do not`() {
        val policy = PlayerStartupPolicy()
        assertEquals(PlayerStartupPolicy.Mode.FIRST, policy.begin(restored = false))
        repeat(3) {
            val mode = policy.begin(restored = false)
            assertEquals(PlayerStartupPolicy.Mode.REPEAT, mode)
            assertFalse(mode.parallelPreparation)
        }
    }

    @Test
    fun `restoration never starts speculative workers even in a fresh process`() {
        val policy = PlayerStartupPolicy()
        val restored = policy.begin(restored = true)
        assertEquals(PlayerStartupPolicy.Mode.RESTORED, restored)
        assertFalse(restored.parallelPreparation)
        assertEquals(PlayerStartupPolicy.Mode.REPEAT, policy.begin(restored = false))
        assertEquals(PlayerStartupPolicy.Mode.RESTORED, policy.begin(restored = true))
    }

    @Test
    fun `fresh process uses parallel preparation independently`() {
        val first = PlayerStartupPolicy()
        assertTrue(first.begin(restored = false).parallelPreparation)
        assertFalse(first.begin(restored = false).parallelPreparation)
        assertTrue(PlayerStartupPolicy().begin(restored = false).parallelPreparation)
    }
}
