package com.lunaplayer.ui.controller

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.asynclayoutinflater.appcompat.AsyncAppCompatFactory
import androidx.asynclayoutinflater.view.AsyncLayoutInflater
import java.util.concurrent.Executor

/**
 * Starts the first page in parallel with the Activity shell, without retaining views
 * across Activities. All binding, attachment and callbacks stay on the main thread.
 */
internal class SettingsPageInflater(context: Context) {
    private val inflater = AsyncLayoutInflater(context, AsyncAppCompatFactory())
    private val main = Handler(Looper.getMainLooper())
    private var released = false
    private var firstLayout: Int? = null
    private var firstView: ViewGroup? = null
    private var firstCallback: ((ViewGroup) -> Unit)? = null

    val hasPreparedFirst: Boolean get() = firstView != null

    fun prepareFirst(layout: Int, onPrepared: () -> Unit = {}) {
        check(firstLayout == null && !released)
        firstLayout = layout
        // Every dashboard page root declares match_parent / wrap_content.
        // The shell's parent is not available yet; assign the equivalent params before attachment.
        inflateTimed(layout, null) { page ->
            page.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            val callback = firstCallback
            if (callback == null) {
                firstView = page
                onPrepared()
            } else {
                firstCallback = null
                firstLayout = null
                callback(page)
            }
        }
    }

    fun inflate(layout: Int, parent: ViewGroup, done: (ViewGroup) -> Unit) {
        if (released) return
        if (layout == firstLayout) {
            val prepared = firstView
            if (prepared != null) {
                firstView = null
                firstLayout = null
                done(prepared)
            } else {
                firstCallback = done
            }
            return
        }
        inflateTimed(layout, parent, done)
    }

    private fun inflateTimed(layout: Int, parent: ViewGroup?, done: (ViewGroup) -> Unit) {
        val requestedAt = SystemClock.elapsedRealtime()
        // AsyncLayoutInflater calls the executor on its worker after successful inflation,
        // or on the UI thread after fallback inflation. Observe that boundary, then dispatch.
        val dispatch = Executor { task ->
            val finishedAt = SystemClock.elapsedRealtime()
            val worker = Looper.myLooper() != Looper.getMainLooper()
            main.post {
                if (!released) {
                    Log.i("LunaSettings", "inflateTiming: layout=$layout worker=$worker " +
                        "requestToInflatedMs=${finishedAt - requestedAt} " +
                        "dispatchMs=${SystemClock.elapsedRealtime() - finishedAt}")
                }
                // Always execute the library callback so it can return its request to the pool.
                task.run()
            }
        }
        inflater.inflate(layout, parent, dispatch) { view, _, _ ->
            if (!released) done(view as ViewGroup)
        }
    }

    fun release() {
        released = true
        firstCallback = null
        firstView = null
        firstLayout = null
    }
}
