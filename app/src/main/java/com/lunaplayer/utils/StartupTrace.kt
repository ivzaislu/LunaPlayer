package com.lunaplayer.utils

import android.os.SystemClock
import android.os.Trace
import android.util.Log

/** Short trace sections for the system profiler; log only unusually long work. */
internal inline fun <T> startupTrace(name: String, block: () -> T): T {
    val startedAt = SystemClock.elapsedRealtime()
    Trace.beginSection("Luna:$name")
    try {
        return block()
    } finally {
        Trace.endSection()
        val ms = SystemClock.elapsedRealtime() - startedAt
        if (ms >= 16) Log.i("LunaStartup", "$name: ms=$ms")
    }
}
