package com.lunaplayer.ui.controller

import android.app.Dialog
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Observer
import com.lunaplayer.R
import com.lunaplayer.logic.AudioMixerLogic
import com.lunaplayer.ui.ChoiceDialog
import com.lunaplayer.viewmodel.GlobalSettingsViewModel
import kotlin.math.roundToInt

/** Управляет окном микшера, его наблюдателями и вложенным выбором пресета. */
internal class AudioMixDialogController {
    private var activeDialog: Dialog? = null
    private var cleanupCurrent: (() -> Unit)? = null

    fun show(activity: ComponentActivity, settingsViewModel: GlobalSettingsViewModel): Dialog {
        dismiss()
        val dialog = Dialog(activity, R.style.Theme_App_Dialog)
        dialog.setContentView(R.layout.dialog_audio_mix)
        activeDialog = dialog

        val presetButton = dialog.findViewById<Button>(R.id.spinner_preset)
        val slidersContainer = dialog.findViewById<LinearLayout>(R.id.sliders_container)
        val hint = dialog.findViewById<TextView>(R.id.mix_mode_hint)
        val btnReset = dialog.findViewById<Button>(R.id.btn_reset)
        val btnClose = dialog.findViewById<Button>(R.id.btn_close)
        var presetDialog: Dialog? = null

        // Порядок каналов и диапазон 0–200% не меняются.
        data class Channel(val key: String, val seek: SeekBar, val value: TextView)
        val channels = listOf(
            Channel("front", dialog.findViewById(R.id.seek_front), dialog.findViewById(R.id.val_front)),
            Channel("center", dialog.findViewById(R.id.seek_center), dialog.findViewById(R.id.val_center)),
            Channel("rear", dialog.findViewById(R.id.seek_rear), dialog.findViewById(R.id.val_rear)),
            Channel("middle", dialog.findViewById(R.id.seek_middle), dialog.findViewById(R.id.val_middle)),
            Channel("lfe", dialog.findViewById(R.id.seek_lfe), dialog.findViewById(R.id.val_lfe))
        )
        val presets = AudioMixerLogic.MixPreset.entries
        val presetNames = presets.map { activity.getString(it.titleResId) }

        fun currentPreset(): AudioMixerLogic.MixPreset =
            presets.find { it.id == settingsViewModel.mixPresetId.value } ?: AudioMixerLogic.MixPreset.STANDARD

        fun updateText(channel: Channel, progress: Int) {
            channel.value.text = activity.getString(R.string.percentage_int_format, progress)
        }

        fun renderPreset() {
            val preset = currentPreset()
            val custom = preset == AudioMixerLogic.MixPreset.CUSTOM
            presetButton.text = activity.getString(preset.titleResId)
            hint.setText(if (custom) R.string.luna_mix_custom_hint else R.string.luna_mix_readonly_hint)
            slidersContainer.alpha = if (custom) 1f else 0.65f
            val params = AudioMixerLogic.getParamsForPreset(preset, settingsViewModel.repository)
            val values = listOf(params.front, params.center, params.rear, params.middle, params.lfe)
            channels.forEachIndexed { index, channel ->
                channel.seek.isEnabled = custom
                channel.seek.isFocusable = custom
                // Округление устраняет потерю процента при чтении Float из настроек.
                channel.seek.progress = (values[index] * 100).roundToInt().coerceIn(0, channel.seek.max)
                updateText(channel, channel.seek.progress)
            }
            btnReset.isEnabled = custom
            btnReset.isFocusable = custom
        }

        channels.forEach { channel ->
            channel.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    updateText(channel, progress)
                    if (activeDialog === dialog && fromUser && currentPreset() == AudioMixerLogic.MixPreset.CUSTOM) {
                        settingsViewModel.updateCustomMixParam(channel.key, progress / 100f)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        presetButton.setOnClickListener {
            if (presetDialog?.isShowing == true) return@setOnClickListener
            presetDialog = ChoiceDialog.show(
                activity, activity.getString(R.string.pref_downmix_preset), presetNames, presets.indexOf(currentPreset())
            ) { index ->
                if (activeDialog === dialog && dialog.isShowing) settingsViewModel.setMixPreset(presets[index].id)
            }
        }

        // Наблюдатели принадлежат конкретному окну, а не всему времени жизни Activity.
        val paramsObserver = Observer<AudioMixerLogic.MixParams> {
            if (currentPreset() == AudioMixerLogic.MixPreset.CUSTOM) renderPreset()
        }
        val presetObserver = Observer<Int> { renderPreset() }
        val cleanup: () -> Unit = {
            presetDialog?.dismiss()
            presetDialog = null
            settingsViewModel.mixParams.removeObserver(paramsObserver)
            settingsViewModel.mixPresetId.removeObserver(presetObserver)
            channels.forEach { it.seek.setOnSeekBarChangeListener(null) }
            presetButton.setOnClickListener(null)
            btnReset.setOnClickListener(null)
            btnClose.setOnClickListener(null)
        }
        cleanupCurrent = cleanup
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
                cleanupCurrent = null
                cleanup()
            }
        }
        settingsViewModel.mixParams.observe(activity, paramsObserver)
        settingsViewModel.mixPresetId.observe(activity, presetObserver)

        btnReset.setOnClickListener { settingsViewModel.resetCustomMixParams() }
        btnClose.setOnClickListener { dialog.dismiss() }
        renderPreset()
        dialog.show()
        val metrics = activity.resources.displayMetrics
        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            setLayout(
                (600 * metrics.density).roundToInt().coerceAtMost((metrics.widthPixels * 0.94f).toInt()),
                (metrics.heightPixels * 0.92f).roundToInt()
            )
        }
        presetButton.requestFocus()
        return dialog
    }

    /** При замене окна или уничтожении Activity сразу освобождаем его наблюдателей. */
    fun dismiss() {
        val dialog = activeDialog ?: return
        activeDialog = null
        dialog.setOnDismissListener(null)
        val cleanup = cleanupCurrent
        cleanupCurrent = null
        cleanup?.invoke()
        dialog.dismiss()
    }
}
