package com.lunaplayer.ui

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnPreDraw
import com.lunaplayer.R
import com.lunaplayer.ui.controller.SettingsNavigationController
import com.lunaplayer.ui.controller.SettingsPageInflater
import com.lunaplayer.utils.IntentUtils
import com.lunaplayer.utils.isLunaTv
import com.lunaplayer.utils.startupTrace
import com.lunaplayer.viewmodel.GlobalSettingsViewModel
import com.lunaplayer.viewmodel.UpdateViewModel

/** Standalone host, used by the browser and the existing player entry points. */
class GlobalSettingsActivity : AppCompatActivity() {
    private val updateViewModel: UpdateViewModel by viewModels()
    private val settingsViewModel: GlobalSettingsViewModel by viewModels()
    private var screen: GlobalSettingsScreen? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val createdAt = SystemClock.elapsedRealtime()
        startupTrace("settings.superCreate") { super.onCreate(savedInstanceState) }
        val focusItemId = if (savedInstanceState == null) intent.getIntExtra("FOCUS_ITEM_ID", 0) else 0
        val openedAt = intent.getLongExtra(IntentUtils.EXTRA_SETTINGS_OPENED_AT, 0L)
        val inflater = SettingsPageInflater(this)
        inflater.prepareFirst(SettingsNavigationController.initialPageLayout(savedInstanceState, focusItemId))
        startupTrace("settings.displayMode") { preservePlayerDisplayMode() }
        val root = startupTrace("settings.shellInflate") {
            layoutInflater.inflate(R.layout.activity_global_settings, null, false).also { setContentView(it) }
        }
        val inflatedAt = SystemClock.elapsedRealtime()
        screen = GlobalSettingsScreen(
            host = this,
            root = root,
            owner = this,
            pageInflater = inflater,
            openedAt = openedAt,
            settingsModel = { settingsViewModel },
            updateModel = { updateViewModel },
            onClose = { finish() },
            onReset = ::reopenAfterReset
        ).also { it.setup(savedInstanceState, focusItemId) }

        window.decorView.doOnPreDraw {
            val now = SystemClock.elapsedRealtime()
            val launchMs = if (savedInstanceState == null && openedAt in 1L..createdAt) now - openedAt else -1L
            Log.i("LunaSettings", "firstPreDraw: launchMs=$launchMs createMs=${now - createdAt} inflateMs=${inflatedAt - createdAt}")
        }
        onBackPressedDispatcher.addCallback(this) {
            if (screen?.handleBack() != true) finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun preservePlayerDisplayMode() {
        val modeId = intent.getIntExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, 0)
        if (!isLunaTv() || modeId <= 0) return
        if (windowManager.defaultDisplay.supportedModes.none { it.modeId == modeId }) return
        window.attributes = window.attributes.apply { preferredDisplayModeId = modeId }
    }

    private fun reopenAfterReset() {
        startActivity(Intent(this, GlobalSettingsActivity::class.java).apply {
            putExtra("FOCUS_ITEM_ID", R.id.item_reset_settings)
            val modeId = intent.getIntExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, 0)
            if (modeId > 0) putExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, modeId)
        })
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        screen?.saveState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (screen?.handleKey(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        screen?.release()
        screen = null
        super.onDestroy()
    }
}
