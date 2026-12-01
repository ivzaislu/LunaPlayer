package com.lunaplayer.utils

/** Main-thread-only, process-local policy. Never retains an Activity or inflated View. */
internal class PlayerStartupPolicy {
    private var hasStartedPlayer = false

    enum class Mode(val parallelPreparation: Boolean) {
        FIRST(true),
        REPEAT(false),
        RESTORED(false)
    }

    /**
     * Call only after excluding launcher/PiP trampoline launches. On a repeat launch
     * the model can be ready before either speculative worker, causing a blocking join
     * and two simultaneous OSD inflations. Use the original synchronous path instead.
     * A restored player also warms the process but must not prepare a new intent.
     */
    fun begin(restored: Boolean): Mode {
        val mode = when {
            restored -> Mode.RESTORED
            hasStartedPlayer -> Mode.REPEAT
            else -> Mode.FIRST
        }
        hasStartedPlayer = true
        return mode
    }
}
