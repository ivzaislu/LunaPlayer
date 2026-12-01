package com.lunaplayer.utils

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask

/**
 * Overlap pure startup preparation with independent UI initialization. If the executor
 * has not started yet, the consumer runs the task itself. A running task is joined
 * only at the original point of use; never run the parser twice.
 */
internal class StartupPreparation<T>(executor: Executor, prepare: () -> T) {
    private val task = FutureTask<T> { prepare() }

    init {
        executor.execute(task)
    }

    fun consume(): T {
        task.run()
        return try {
            task.get()
        } catch (error: ExecutionException) {
            throw (error.cause ?: error)
        }
    }

    companion object {
        // Only a fresh external playlist uses this worker. No Activity is retained.
        val worker = Executor { command ->
            Thread(command, "LunaStartupPlaylist").start()
        }
    }
}
