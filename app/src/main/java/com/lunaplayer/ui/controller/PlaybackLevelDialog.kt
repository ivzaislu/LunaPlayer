package com.lunaplayer.ui.controller

import android.app.Dialog
import android.content.Context
import android.view.KeyEvent
import android.widget.SeekBar
import android.widget.TextView
import com.lunaplayer.R

/** Управляет одним диалогом ползунка без привязки к Fragment или ViewModel. */
internal class PlaybackLevelDialog {
    private var dialog: Dialog? = null
    val isShowing: Boolean get() = dialog?.isShowing == true

    /**
     * Шаг пульта равен единице. OK закрывает окно; начальное значение не меняет настройки.
     * Контекст и колбэки относятся только к текущему окну.
     */
    fun show(
        context: Context,
        max: Int,
        progress: Int,
        title: (Int) -> String,
        onChange: (Int) -> Unit,
        onDismiss: () -> Unit
    ): Dialog {
        dismissSilently()
        val window = Dialog(context, R.style.Theme_App_Dialog)
        window.setContentView(R.layout.dialog_zoom_level)
        dialog = window

        val titleView = window.findViewById<TextView>(R.id.dialog_title)
        val seekBar = window.findViewById<SeekBar>(R.id.seek_zoom)
        var isDpadChange = false

        seekBar.max = max
        seekBar.progress = progress.coerceIn(0, max)
        titleView.text = title(seekBar.progress)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (dialog !== window) return
                titleView.text = title(progress)
                if (fromUser || isDpadChange) onChange(progress)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekBar.setOnKeyListener { _, keyCode, event ->
            if (dialog !== window || event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                    isDpadChange = true
                    try {
                        seekBar.progress = (seekBar.progress + delta).coerceIn(0, seekBar.max)
                    } finally {
                        isDpadChange = false
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    window.dismiss()
                    true
                }
                else -> false
            }
        }

        window.setOnDismissListener {
            if (dialog === window) {
                dialog = null
                clearListeners(window)
                onDismiss()
            }
        }
        window.show()
        seekBar.requestFocus()
        return window
    }

    /** При замене окна, PiP или уничтожении экрана не открываем меню повторно. */
    fun dismissSilently() {
        val window = dialog ?: return
        dialog = null
        clearListeners(window)
        window.dismiss()
    }

    private fun clearListeners(window: Dialog) {
        window.setOnDismissListener(null)
        window.findViewById<SeekBar>(R.id.seek_zoom)?.apply {
            setOnSeekBarChangeListener(null)
            setOnKeyListener(null)
        }
    }
}
