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
    var isShowing: Boolean = false
        private set
    val canRetain: Boolean get() = screen?.canRetain == true
    private var presentationGeneration = 0L
    private var previousFocusability = playerRoot.descendantFocusability
    private var previousFocusable = playerRoot.isFocusable
    private var previousFocusableInTouchMode = playerRoot.isFocusableInTouchMode
    private var previousAccessibility = playerRoot.importantForAccessibility
    private val parentObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) release()
        else if (!released && isShowing) registry.currentState = parentOwner.lifecycle.currentState
    }

    fun show(openedAt: Long, focusItemId: Int, preparedInflater: SettingsPageInflater? = null) {
        check(!released && !isShowing)
        isShowing = true
        val generation = ++presentationGeneration
        blockPlayerFocus()
        val cached = dashboard
        if (cached != null) {
            preparedInflater?.release()
            screen?.refreshValues()
            cached.visibility = View.VISIBLE
            cached.bringToFront()
            cached.requestFocus()
            registry.currentState = parentOwner.lifecycle.currentState
            screen?.reopen(openedAt, focusItemId)
            logPresentation(cached, openedAt, generation, reused = true)
            return
        }
        registry.currentState = Lifecycle.State.CREATED
        val inflater = preparedInflater ?: SettingsPageInflater(host).also {
            it.prepareFirst(SettingsNavigationController.initialPageLayout(null, focusItemId))
        }
        Log.i("LunaSettings", "embeddedWarmup: requested=${preparedInflater != null} ready=${preparedInflater?.hasPreparedFirst == true}")
        val shellStartedAt = SystemClock.elapsedRealtime()
        val preparedShell = inflater.takePreparedShell()
        val root = preparedShell ?: host.layoutInflater.inflate(R.layout.activity_global_settings, container, false)
        Log.i("LunaSettings", "embeddedShell: reused=${preparedShell != null} inflateMs=${SystemClock.elapsedRealtime() - shellStartedAt}")
        dashboard = root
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
        logPresentation(root, openedAt, generation, reused = false)
    }

    private fun logPresentation(root: View, openedAt: Long, generation: Long, reused: Boolean) {
        root.doOnPreDraw {
            if (!released && isShowing && presentationGeneration == generation) {
                Log.i("LunaSettings", "embeddedFirstPreDraw: launchMs=${SystemClock.elapsedRealtime() - openedAt} reused=$reused")
            }
        }
    }

    private fun blockPlayerFocus() {
        previousFocusability = playerRoot.descendantFocusability
        previousFocusable = playerRoot.isFocusable
        previousFocusableInTouchMode = playerRoot.isFocusableInTouchMode
        previousAccessibility = playerRoot.importantForAccessibility
        // Never change the visibility of the player's SurfaceView.
        playerRoot.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        playerRoot.isFocusableInTouchMode = false
        playerRoot.isFocusable = false
        playerRoot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun handleBack(): Boolean = isShowing && screen?.handleBack() == true
    fun handleKey(event: KeyEvent): Boolean = isShowing && screen?.handleKey(event) == true

    fun hide() {
        if (released || !isShowing) return
        isShowing = false
        presentationGeneration++
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            registry.currentState = Lifecycle.State.CREATED
        }
        screen?.hide()
        dashboard?.visibility = View.GONE
        playerRoot.descendantFocusability = previousFocusability
        playerRoot.isFocusableInTouchMode = previousFocusableInTouchMode
        playerRoot.isFocusable = previousFocusable
        playerRoot.importantForAccessibility = previousAccessibility
    }

    fun release() {
        if (released) return
        hide()
        released = true
        parentOwner.lifecycle.removeObserver(parentObserver)
        registry.currentState = Lifecycle.State.DESTROYED
        screen?.release()
        screen = null
        dashboard?.let { container.removeView(it) }
        dashboard = null
        viewModelStore.clear()
    }
}
