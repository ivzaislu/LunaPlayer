package com.lunaplayer.ui

import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.lunaplayer.R
import com.lunaplayer.ui.controller.SettingsNavigationController
import com.lunaplayer.ui.controller.SettingsPageInflater
import com.lunaplayer.viewmodel.GlobalSettingsViewModel
import com.lunaplayer.viewmodel.UpdateViewModel

/** One dashboard session. Never hides, detaches or replaces the player's SurfaceView. */
internal class EmbeddedSettingsSession(
    private val host: AppCompatActivity,
    private val parentOwner: LifecycleOwner,
    private val playerRoot: ViewGroup,
    private val container: FrameLayout,
    private val onClose: () -> Unit,
    private val onReset: () -> Unit,
    private val onLocaleChanging: () -> Unit
) : LifecycleOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    private val models by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(host.application))
    }
    private var dashboard: View? = null
    private var screen: GlobalSettingsScreen? = null
    private var released = false
    private val previousFocusability = playerRoot.descendantFocusability
    private val previousFocusable = playerRoot.isFocusable
    private val previousFocusableInTouchMode = playerRoot.isFocusableInTouchMode
    private val previousAccessibility = playerRoot.importantForAccessibility
    private val parentObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) release()
        else if (!released) registry.currentState = parentOwner.lifecycle.currentState
    }

    fun show(openedAt: Long, focusItemId: Int) {
        check(!released && dashboard == null)
        registry.currentState = Lifecycle.State.CREATED
        val inflater = SettingsPageInflater(host)
        inflater.prepareFirst(SettingsNavigationController.initialPageLayout(null, focusItemId))
        val root = host.layoutInflater.inflate(R.layout.activity_global_settings, container, false)
        dashboard = root
        // Block background focus/touch without changing the visibility of the video surface.
        playerRoot.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        playerRoot.isFocusableInTouchMode = false
        playerRoot.isFocusable = false
        playerRoot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        root.isClickable = true
        root.isFocusableInTouchMode = true
        root.isSaveFromParentEnabled = false
        container.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.requestFocus()
        screen = GlobalSettingsScreen(
            host = host, root = root, owner = this, pageInflater = inflater,
            openedAt = openedAt,
            settingsModel = { models[GlobalSettingsViewModel::class.java] },
            updateModel = { models[UpdateViewModel::class.java] },
            onClose = onClose, onReset = onReset, onLocaleChanging = onLocaleChanging
        ).also { it.setup(null, focusItemId) }
        parentOwner.lifecycle.addObserver(parentObserver)
        root.doOnPreDraw {
            if (!released) Log.i("LunaSettings", "embeddedFirstPreDraw: launchMs=${SystemClock.elapsedRealtime() - openedAt}")
        }
    }

    fun handleBack(): Boolean = screen?.handleBack() == true
    fun handleKey(event: KeyEvent): Boolean = screen?.handleKey(event) == true

    fun release() {
        if (released) return
        released = true
        parentOwner.lifecycle.removeObserver(parentObserver)
        registry.currentState = Lifecycle.State.DESTROYED
        screen?.release()
        screen = null
        dashboard?.let { container.removeView(it) }
        dashboard = null
        viewModelStore.clear()
        playerRoot.descendantFocusability = previousFocusability
        playerRoot.isFocusableInTouchMode = previousFocusableInTouchMode
        playerRoot.isFocusable = previousFocusable
        playerRoot.importantForAccessibility = previousAccessibility
    }
}
