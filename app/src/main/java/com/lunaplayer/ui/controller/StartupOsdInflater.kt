package com.lunaplayer.ui.controller

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.asynclayoutinflater.appcompat.AsyncAppCompatFactory
import androidx.asynclayoutinflater.view.AsyncLayoutInflater
import com.lunaplayer.R
import java.util.concurrent.Executor

/**
 * One optional detached OSD layout per cold TV Activity. No SurfaceView, listeners
 * or controller bindings are created on the worker. Never wait for the worker on UI.
 */
internal class StartupOsdInflater(context: Context) {
    private val lock = Any()
    private var accepting = true
    private var ready: ViewGroup? = null

    init {
        val startedAt = SystemClock.elapsedRealtime()
        // The callback only transfers ownership of a detached view tree. If AndroidX
        // has to fall back to main-thread inflation, it cannot delay the main caller
        // waiting for us: take() is non-blocking apart from the tiny ownership lock.
        AsyncLayoutInflater(context, AsyncAppCompatFactory()).inflate(
            R.layout.player_osd_panels, null, Executor { it.run() }
        ) { view, _, _ ->
            val accepted = synchronized(lock) {
                if (accepting) {
                    ready = view as ViewGroup
                    true
                } else false
            }
            Log.i("LunaStartup", "osd.prepare: worker=${Looper.myLooper() != Looper.getMainLooper()} " +
                "elapsedMs=${SystemClock.elapsedRealtime() - startedAt} accepted=$accepted")
        }
    }

    fun take(): ViewGroup? = synchronized(lock) {
        accepting = false
        ready.also { ready = null }
    }

    fun release() {
        take()
    }

    companion object {
        /** Insert both original children, not an extra wrapper; preserve z-order and margins. */
        fun install(root: View, inflater: LayoutInflater, prepared: ViewGroup?) {
            val placeholder = root.findViewById<View>(R.id.player_osd_placeholder) ?: return
            val parent = placeholder.parent as ViewGroup
            val startedAt = SystemClock.elapsedRealtime()
            val cpuStartedAt = SystemClock.currentThreadTimeMillis()
            val panels = prepared ?: inflater.inflate(R.layout.player_osd_panels, parent, false) as ViewGroup
            check(panels.childCount == 2)
            var index = parent.indexOfChild(placeholder)
            parent.removeViewAt(index)
            while (panels.childCount > 0) {
                val child = panels.getChildAt(0)
                val params = child.layoutParams
                panels.removeViewAt(0)
                parent.addView(child, index++, params)
            }
            Log.i("LunaStartup", "osd.install: reused=${prepared != null} ms=${SystemClock.elapsedRealtime() - startedAt} " +
                "cpuMs=${SystemClock.currentThreadTimeMillis() - cpuStartedAt}")
        }
    }
}
