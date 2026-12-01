package com.lunaplayer.utils

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class StartupPreparationTest {
    @Test
    fun `ready worker result is reused without parsing twice`() {
        val calls = AtomicInteger()
        val finished = CountDownLatch(1)
        val executor = Executor { command ->
            Thread {
                command.run()
                finished.countDown()
            }.start()
        }
        val preparation = StartupPreparation(executor) { calls.incrementAndGet(); "playlist" }
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertEquals("playlist", preparation.consume())
        assertEquals(1, calls.get())
    }

    @Test
    fun `consumer runs queued preparation once if worker has not started`() {
        lateinit var queued: Runnable
        val calls = AtomicInteger()
        val preparation = StartupPreparation(Executor { queued = it }) {
            calls.incrementAndGet()
        }
        assertEquals(1, preparation.consume())
        queued.run()
        assertEquals(1, calls.get())
    }

    @Test
    fun `nullable parser result is retained`() {
        val preparation = StartupPreparation<String?>(Executor { it.run() }) { null }
        assertNull(preparation.consume())
    }

    @Test
    fun `original validation failure is propagated to caller`() {
        val failure = IllegalArgumentException("Invalid playlist")
        val preparation = StartupPreparation<String>(Executor { it.run() }) { throw failure }
        try {
            preparation.consume()
            fail("Expected validation failure")
        } catch (error: IllegalArgumentException) {
            assertSame(failure, error)
        }
    }
}
