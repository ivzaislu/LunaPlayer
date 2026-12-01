package com.lunaplayer.ui

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import com.lunaplayer.utils.isLunaTv
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.os.LocaleListCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lunaplayer.BuildConfig
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.OpenSourceLicenses
import com.lunaplayer.logic.UpdateInfo
import com.lunaplayer.model.MenuItem
import com.lunaplayer.model.PlaybackSpeed
import com.lunaplayer.player.DoviBridge
import com.lunaplayer.ui.adapter.SideMenuAdapter
import com.lunaplayer.ui.controller.AudioMixDialogController
import com.lunaplayer.ui.controller.SettingsNavigationController
import com.lunaplayer.ui.controller.SettingsPageInflater
import com.lunaplayer.utils.LocaleUtils
import com.lunaplayer.utils.IntentUtils
import com.lunaplayer.utils.startupTrace
import com.lunaplayer.viewmodel.GlobalSettingsViewModel
import com.lunaplayer.viewmodel.UpdateViewModel

class GlobalSettingsActivity : AppCompatActivity() {

    private lateinit var navigation: SettingsNavigationController
    private var pageInflater: SettingsPageInflater? = null

    private val updateViewModel: UpdateViewModel by viewModels()
    private val settingsViewModel: GlobalSettingsViewModel by viewModels()

    private var updateDialog: Dialog? = null
    private val audioMixDialog = AudioMixDialogController()

    // UI Elements (lateinit, так как они инициализируются в bindViews)
    private lateinit var itemSubtitleStyle: LinearLayout
    private lateinit var btnClose: ImageButton
    private lateinit var itemExit: LinearLayout
    private lateinit var itemDecoder: LinearLayout
    private lateinit var itemAutoPip: LinearLayout
    private lateinit var switchAutoPip: SwitchCompat
    private lateinit var textDecoderDesc: TextView
    private lateinit var textDecoderValue: TextView
    private lateinit var itemHdr10Plus: LinearLayout
    private lateinit var switchHdr10Plus: SwitchCompat
    private lateinit var itemTunneling: LinearLayout
    private lateinit var switchTunneling: SwitchCompat
    private lateinit var itemHdAudioIec: LinearLayout
    private lateinit var switchHdAudioIec: SwitchCompat
    private lateinit var itemDv: LinearLayout
    private lateinit var textDvValue: TextView
    private lateinit var itemAfr: LinearLayout
    private lateinit var switchAfr: SwitchCompat
    private lateinit var textAfrDesc: TextView
    private lateinit var itemAfrResolution: LinearLayout
    private lateinit var switchAfrResolution: SwitchCompat
    private lateinit var itemAfrFpsCorrection: LinearLayout
    private lateinit var switchAfrFpsCorrection: SwitchCompat
    private lateinit var itemAfrDoubleRefresh: LinearLayout
    private lateinit var switchAfrDoubleRefresh: SwitchCompat
    private lateinit var itemAfrSkip24: LinearLayout
    private lateinit var switchAfrSkip24: SwitchCompat
    private lateinit var itemAfrPause: LinearLayout
    private lateinit var textAfrPauseValue: TextView
    private lateinit var itemAfrSkipShorts: LinearLayout
    private lateinit var switchAfrSkipShorts: SwitchCompat
    private lateinit var itemSkipSilence: LinearLayout
    private lateinit var switchSkipSilence: SwitchCompat
    private lateinit var textSkipSilenceDesc: TextView
    private lateinit var itemBoost: LinearLayout
    private lateinit var textBoostValue: TextView
    private lateinit var itemAudioLang: LinearLayout
    private lateinit var textAudioLangValue: TextView
    private lateinit var itemSubLang: LinearLayout
    private lateinit var textSubLangValue: TextView
    private lateinit var itemSubtitleAuto: LinearLayout
    private lateinit var textSubtitleAutoValue: TextView
    private lateinit var itemDownmix: LinearLayout
    private lateinit var switchDownmix: SwitchCompat
    private lateinit var itemDownmixConfig: LinearLayout
    private lateinit var itemUpAction: LinearLayout
    private lateinit var textUpActionValue: TextView
    private lateinit var itemOkAction: LinearLayout
    private lateinit var textOkActionValue: TextView
    private lateinit var itemDefaultSpeed: LinearLayout
    private lateinit var textDefaultSpeedValue: TextView
    private lateinit var itemResumeAction: LinearLayout
    private lateinit var textResumeActionValue: TextView
    private lateinit var itemExternalPosition: LinearLayout
    private lateinit var textExternalPositionValue: TextView
    private lateinit var itemGestureVolume: LinearLayout
    private lateinit var switchGestureVolume: SwitchCompat
    private lateinit var itemSwipeAction: LinearLayout
    private lateinit var textSwipeActionValue: TextView
    private lateinit var itemUpdate: LinearLayout
    private lateinit var textUpdate: TextView
    private lateinit var textUpdateDesc: TextView
    private lateinit var itemAppLanguage: LinearLayout
    private lateinit var textAppLanguageValue: TextView
    private lateinit var itemRememberZoom: LinearLayout
    private lateinit var switchRememberZoom: SwitchCompat
    private lateinit var itemShowIndex: LinearLayout
    private lateinit var switchShowIndex: SwitchCompat
    private lateinit var itemConfirmExit: LinearLayout
    private lateinit var switchConfirmExit: SwitchCompat
    private lateinit var itemBackButton: LinearLayout
    private lateinit var switchBackButton: SwitchCompat
    private lateinit var itemControlButtons: LinearLayout
    private lateinit var textControlButtonsValue: TextView
    private lateinit var itemShowClock: LinearLayout
    private lateinit var textShowClockValue: TextView
    private lateinit var itemPauseDim: LinearLayout
    private lateinit var textPauseDimValue: TextView
    private lateinit var itemLiveMode: LinearLayout
    private lateinit var switchLiveMode: SwitchCompat
    private lateinit var itemRememberAudio: LinearLayout
    private lateinit var textRememberAudioValue: TextView
    private lateinit var itemAudioPriority: LinearLayout
    private lateinit var textAudioPriorityValue: TextView
    private lateinit var itemTrackChangeInfo: LinearLayout
    private lateinit var switchTrackChangeInfo: SwitchCompat
    private lateinit var itemBufferDisplay: LinearLayout
    private lateinit var textBufferDisplayValue: TextView
    private lateinit var itemBufferSize: LinearLayout
    private lateinit var textBufferSizeValue: TextView

    // Список языков для выбора аудио/субтитров (ISO 639-1)
    private val trackLanguages = listOf(
        SettingsRepository.TRACK_DEFAULT,
        SettingsRepository.TRACK_DEVICE,
        "en",   // English
        "ru",   // Русский
        "uk",   // Українська
        "be",   // Беларуская
        "kk",   // Қазақ тілі
        "uz",   // Oʻzbek
        "az",   // Azərbaycan
        "hy",   // Հայերեն (Армянский)
        "ka",   // ქართული (Грузинский)
        "ky",   // Кыргызча
        "tg",   // Тоҷикӣ
        "tk",   // Türkmen
        "ro",   // Română (Молдова)
        // Остальной мир
        "de", "fr", "es", "it", "ja", "ko", "zh"
    )

    // Список языков для интерфейса приложения (ISO 639-1)
    private val appLanguageCodes = listOf(
        SettingsRepository.LANG_SYSTEM_DEFAULT,
        "en",
        "ru",
        "be",
        "uk",
        "zh"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        val createdAt = SystemClock.elapsedRealtime()
        startupTrace("settings.superCreate") { super.onCreate(savedInstanceState) }
        val focusItemId = if (savedInstanceState == null) intent.getIntExtra("FOCUS_ITEM_ID", 0) else 0
        val inflater = SettingsPageInflater(this)
        pageInflater = inflater
        // Start the chosen page before creating the shell; both use this Activity's theme.
        inflater.prepareFirst(SettingsNavigationController.initialPageLayout(savedInstanceState, focusItemId))
        startupTrace("settings.displayMode") { preservePlayerDisplayMode() }
        startupTrace("settings.shellInflate") { setContentView(R.layout.activity_global_settings) }
        val inflatedAt = SystemClock.elapsedRealtime()

        bindShell()
        navigation = SettingsNavigationController(
            activity = this,
            inflatePage = inflater::inflate,
            onPageCreated = ::bindPage
        )
        navigation.setup(savedInstanceState, focusItemId)
        // После пересоздания (смена языка) пункт из интента повторно не открываем
        navigation.handleInitialFocus(focusItemId) { focusItemId ->
            if (focusItemId == R.id.item_update && updateViewModel.isUpdateChannelConfigured) {
                val info = updateViewModel.updateInfo.value
                if (info != null) {
                    showUpdateDialog(info)
                } else {
                    updateViewModel.forceCheckUpdates()
                }
            }
        }
        navigation.startTrackingFocus()

        window.decorView.doOnPreDraw {
            val now = SystemClock.elapsedRealtime()
            val requestedAt = intent.getLongExtra(IntentUtils.EXTRA_SETTINGS_OPENED_AT, 0L)
            val launchMs = if (savedInstanceState == null && requestedAt in 1L..createdAt) now - requestedAt else -1L
            Log.i("LunaSettings", "firstPreDraw: launchMs=$launchMs createMs=${now - createdAt} inflateMs=${inflatedAt - createdAt}")
        }

        // "Назад" из настроек категории возвращает к списку категорий, из списка - закрывает экран
        onBackPressedDispatcher.addCallback(this) {
            if (!navigation.handleBack()) finish()
        }
    }

    /** Применяем только существующий режим текущего дисплея; обычный вход из медиатеки не меняем. */
    @Suppress("DEPRECATION")
    private fun preservePlayerDisplayMode() {
        val modeId = intent.getIntExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, 0)
        if (!isLunaTv() || modeId <= 0) return
        if (windowManager.defaultDisplay.supportedModes.none { it.modeId == modeId }) return
        window.attributes = window.attributes.apply { preferredDisplayModeId = modeId }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::navigation.isInitialized) navigation.saveState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::navigation.isInitialized && navigation.handleKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /** Слушатели и наблюдатели подключаются один раз при первом создании страницы. */
    private fun bindPage(sectionId: Int) {
        when (sectionId) {
            R.id.section_playback -> bindPlayback()
            R.id.section_ui -> bindUi()
            R.id.section_video -> bindVideo()
            R.id.section_audio -> bindAudio()
            R.id.section_subtitles -> bindSubtitles()
            R.id.section_network -> bindNetwork()
            R.id.section_control -> bindControl()
            R.id.section_app -> bindApp()
        }
    }

    private fun bindShell() {
        btnClose = findViewById(R.id.btn_close)

        btnClose.setOnClickListener { finish() }

        var crashCounter = 0

        findViewById<TextView>(R.id.settings_header).setOnClickListener {
            crashCounter++
            if (crashCounter >= 5) {
                throw RuntimeException("Test Crash: This is a simulated exception!")
            }
        }
    }

    private fun bindPlayback() {
        itemAutoPip = findViewById(R.id.item_auto_pip)

        itemAutoPip.visibility = if (isLunaTv()) View.GONE else View.VISIBLE

        switchAutoPip = findViewById(R.id.switch_auto_pip)

        itemDefaultSpeed = findViewById(R.id.item_default_speed)

        textDefaultSpeedValue = findViewById(R.id.text_default_speed_value)

        itemResumeAction = findViewById(R.id.item_resume_mode)

        textResumeActionValue = findViewById(R.id.text_resume_mode_value)

        itemExternalPosition = findViewById(R.id.item_external_position)

        textExternalPositionValue = findViewById(R.id.text_external_position_value)

        itemLiveMode = findViewById(R.id.item_live_mode)

        switchLiveMode = findViewById(R.id.switch_live_mode)

        itemAutoPip.setOnClickListener {
            settingsViewModel.toggleAutoPip(!switchAutoPip.isChecked)
        }

        itemDefaultSpeed.setOnClickListener {
            // Список скоростей и своя скорость из меню плеера
            val custom = settingsViewModel.getCustomPlaybackSpeed()
            val speeds = PlaybackSpeed.entries.map { it.value } + custom
            val options = PlaybackSpeed.entries.map { it.label } +
                getString(R.string.playback_speed_custom_value, PlaybackSpeed.label(custom))
            val current = settingsViewModel.defaultPlaybackSpeed.value ?: 1.0f
            val currentIndex = PlaybackSpeed.preset(current)?.ordinal
                ?: options.lastIndex.takeIf { kotlin.math.abs(custom - current) < 0.001f } ?: -1
            showSingleChoiceDialog(getString(R.string.pref_default_speed), options, currentIndex) {
                settingsViewModel.setDefaultPlaybackSpeed(speeds[it])
            }
        }

        listOf(false to R.id.item_skip_intro_mode, true to R.id.item_skip_credits_mode).forEach { (credits, id) ->
            findViewById<View>(id).setOnClickListener {
                val options = listOf(R.string.skip_mode_off, R.string.skip_mode_manual, R.string.skip_mode_auto)
                    .map { getString(it) }
                val mode = if (credits) settingsViewModel.creditsSkipMode.value else settingsViewModel.introSkipMode.value
                showSingleChoiceDialog(getString(if (credits) R.string.pref_skip_credits_mode else R.string.pref_skip_intro_mode),
                    options, mode ?: SettingsRepository.SEGMENT_SKIP_MANUAL) {
                    settingsViewModel.setSegmentSkipMode(credits, it)
                }
            }
        }

        itemResumeAction.setOnClickListener {
            val options = listOf(getString(R.string.resume_mode_ask), getString(R.string.resume_mode_always), getString(R.string.resume_mode_never))
            showSingleChoiceDialog(getString(R.string.pref_resume_mode), options, settingsViewModel.resumeModeAction.value ?: 0) {
                settingsViewModel.setResumeModeAction(it)
            }
        }

        itemExternalPosition.setOnClickListener {
            val options = listOf(getString(R.string.external_position_apply), getString(R.string.external_position_ask))
            showSingleChoiceDialog(getString(R.string.pref_external_position), options, settingsViewModel.externalPositionMode.value ?: SettingsRepository.EXTERNAL_POSITION_APPLY) {
                settingsViewModel.setExternalPositionMode(it)
            }
        }

        itemLiveMode.setOnClickListener { settingsViewModel.toggleLiveMode(!switchLiveMode.isChecked) }

        settingsViewModel.isAutoPipEnabled.observe(this) { switchAutoPip.isChecked = it }

        settingsViewModel.defaultPlaybackSpeed.observe(this) { textDefaultSpeedValue.text = PlaybackSpeed.label(it) }

        fun skipModeLabel(mode: Int): String = getString(when (mode) {
            SettingsRepository.SEGMENT_SKIP_OFF -> R.string.skip_mode_off
            SettingsRepository.SEGMENT_SKIP_AUTO -> R.string.skip_mode_auto
            else -> R.string.skip_mode_manual
        })

        settingsViewModel.introSkipMode.observe(this) {
            findViewById<TextView>(R.id.text_skip_intro_mode).text = skipModeLabel(it)
        }

        settingsViewModel.creditsSkipMode.observe(this) {
            findViewById<TextView>(R.id.text_skip_credits_mode).text = skipModeLabel(it)
        }

        settingsViewModel.resumeModeAction.observe(this) { action ->
            textResumeActionValue.text = when (action) {
                SettingsRepository.RESUME_NEVER -> getString(R.string.resume_mode_never)
                SettingsRepository.RESUME_ALWAYS -> getString(R.string.resume_mode_always)
                else -> getString(R.string.resume_mode_ask)
            }
        }

        settingsViewModel.externalPositionMode.observe(this) { mode ->
            textExternalPositionValue.text = if (mode == SettingsRepository.EXTERNAL_POSITION_ASK)
                getString(R.string.external_position_ask) else getString(R.string.external_position_apply)
        }

        settingsViewModel.isLiveModeEnabled.observe(this) { switchLiveMode.isChecked = it }
    }

    private fun bindUi() {
        itemRememberZoom = findViewById(R.id.item_remember_zoom)

        switchRememberZoom = findViewById(R.id.switch_remember_zoom)

        itemShowIndex = findViewById(R.id.item_show_index)

        switchShowIndex = findViewById(R.id.switch_show_index)

        itemControlButtons = findViewById(R.id.item_control_buttons)

        textControlButtonsValue = findViewById(R.id.text_control_buttons_value)

        itemShowClock = findViewById(R.id.item_show_clock)

        textShowClockValue = findViewById(R.id.text_show_clock_value)

        itemPauseDim = findViewById(R.id.item_pause_dim)

        textPauseDimValue = findViewById(R.id.text_pause_dim_value)

        itemTrackChangeInfo = findViewById(R.id.item_track_change_info)

        switchTrackChangeInfo = findViewById(R.id.switch_track_change_info)

        itemBufferDisplay = findViewById(R.id.item_buffer_display)

        textBufferDisplayValue = findViewById(R.id.text_buffer_display_value)

        itemRememberZoom.setOnClickListener {
            settingsViewModel.toggleRememberZoom(!switchRememberZoom.isChecked)
        }

        itemShowIndex.setOnClickListener {
            settingsViewModel.toggleShowPlaylistIndex(!switchShowIndex.isChecked)
        }

        itemShowClock.setOnClickListener { settingsViewModel.cycleClockTransparency() }

        itemControlButtons.setOnClickListener {
            val keys = availableOsdButtons()
            val hidden = settingsViewModel.hiddenControlButtons.value ?: emptySet()
            val checked = BooleanArray(keys.size) { keys[it] !in hidden }
            ChoiceDialog.showMulti(this, getString(R.string.pref_control_buttons), keys.map { getControlButtonLabel(it) }, checked) { visible ->
                settingsViewModel.setHiddenControlButtons((hidden - keys.toSet()) + keys.filterIndexed { i, _ -> !visible[i] })
            }
        }

        itemTrackChangeInfo.setOnClickListener { settingsViewModel.toggleShowInfoOnTrackChange(!switchTrackChangeInfo.isChecked) }

        itemBufferDisplay.setOnClickListener {
            val options = listOf(getString(R.string.buffer_off), getString(R.string.buffer_panel), getString(R.string.buffer_clock))
            showSingleChoiceDialog(getString(R.string.pref_buffer_display), options, settingsViewModel.bufferDisplayMode.value ?: SettingsRepository.BUFFER_DISPLAY_OFF) {
                settingsViewModel.setBufferDisplayMode(it)
            }
        }

        itemPauseDim.setOnClickListener { settingsViewModel.cyclePauseDimLevel() }

        settingsViewModel.hiddenControlButtons.observe(this) { hidden ->
            val keys = availableOsdButtons()
            val total = keys.size
            val visible = keys.count { it !in hidden }
            textControlButtonsValue.text = getString(R.string.pref_control_buttons_value, visible, total)
        }

        settingsViewModel.isRememberZoomEnabled.observe(this) { switchRememberZoom.isChecked = it }

        settingsViewModel.isShowPlaylistIndexEnabled.observe(this) { switchShowIndex.isChecked = it }

        settingsViewModel.clockTransparency.observe(this) { transparency ->
            textShowClockValue.text = if (transparency == SettingsRepository.CLOCK_OFF) getString(R.string.track_off) else getString(R.string.percentage_int_format, transparency)
        }

        settingsViewModel.pauseDimLevel.observe(this) { level ->
            textPauseDimValue.text = if (level == 0) getString(R.string.track_off) else "$level%"
        }

        settingsViewModel.isShowInfoOnTrackChange.observe(this) { switchTrackChangeInfo.isChecked = it }

        settingsViewModel.bufferDisplayMode.observe(this) { mode ->
            textBufferDisplayValue.text = when (mode) {
                SettingsRepository.BUFFER_DISPLAY_PANEL -> getString(R.string.buffer_panel)
                SettingsRepository.BUFFER_DISPLAY_CLOCK -> getString(R.string.buffer_clock)
                else -> getString(R.string.buffer_off)
            }
        }
    }

    private fun bindVideo() {
        itemDecoder = findViewById(R.id.item_decoder)

        textDecoderDesc = findViewById(R.id.text_decoder_desc)

        textDecoderValue = findViewById(R.id.text_decoder_value)

        itemHdr10Plus = findViewById(R.id.item_hdr10plus)

        switchHdr10Plus = findViewById(R.id.switch_hdr10plus)

        itemTunneling = findViewById(R.id.item_tunneling)

        switchTunneling = findViewById(R.id.switch_tunneling)

        itemDv = findViewById(R.id.item_dv)

        textDvValue = findViewById(R.id.text_dv_value)

        itemAfr = findViewById(R.id.item_afr)

        switchAfr = findViewById(R.id.switch_afr)

        textAfrDesc = findViewById(R.id.text_afr_desc)

        itemAfrResolution = findViewById(R.id.item_afr_resolution)

        switchAfrResolution = findViewById(R.id.switch_afr_resolution)

        itemAfrFpsCorrection = findViewById(R.id.item_afr_fps_correction)

        switchAfrFpsCorrection = findViewById(R.id.switch_afr_fps_correction)

        itemAfrDoubleRefresh = findViewById(R.id.item_afr_double_refresh)

        switchAfrDoubleRefresh = findViewById(R.id.switch_afr_double_refresh)

        itemAfrSkip24 = findViewById(R.id.item_afr_skip_24)

        switchAfrSkip24 = findViewById(R.id.switch_afr_skip_24)

        itemAfrPause = findViewById(R.id.item_afr_pause)

        textAfrPauseValue = findViewById(R.id.text_afr_pause_value)

        itemAfrSkipShorts = findViewById(R.id.item_afr_skip_shorts)

        switchAfrSkipShorts = findViewById(R.id.switch_afr_skip_shorts)

        itemDecoder.setOnClickListener { settingsViewModel.toggleVideoDecoderPriority() }

        findViewById<View>(R.id.item_av1_throughput).setOnClickListener {
            settingsViewModel.toggleAv1Throughput(!findViewById<SwitchCompat>(R.id.switch_av1_throughput).isChecked)
        }

        itemHdr10Plus.setOnClickListener {
            settingsViewModel.toggleHdr10Plus(!switchHdr10Plus.isChecked)
        }

        itemTunneling.setOnClickListener {
            settingsViewModel.toggleTunneling(!switchTunneling.isChecked)
        }

        itemDv.setOnClickListener {
            // Порядок пунктов совпадает с SettingsRepository.DV_MODE_*
            val options = listOf(getString(R.string.dv_mode_off), getString(R.string.dv_mode_auto), getString(R.string.dv_mode_always)) +
                // Конвертация P7 -> 8.1 только при собранной нативной части (lib-dovi-release.aar в app/libs)
                listOfNotNull(getString(R.string.dv_mode_convert).takeIf { DoviBridge.isAvailable() })
            // Конвертация выбрана, но библиотеки нет - режим работает как Авто, его и отмечаем
            val current = (settingsViewModel.dvMode.value ?: SettingsRepository.DV_MODE_AUTO)
                .let { if (it > options.lastIndex) SettingsRepository.DV_MODE_AUTO else it }
            showSingleChoiceDialog(getString(R.string.pref_map_dv), options, current) {
                settingsViewModel.setDvMode(it)
            }
        }

        itemAfr.setOnClickListener {
            settingsViewModel.toggleFrameRateMatching(!switchAfr.isChecked)
        }

        itemAfrResolution.setOnClickListener {
            settingsViewModel.toggleAfrResolutionSwitch(!switchAfrResolution.isChecked)
        }

        itemAfrFpsCorrection.setOnClickListener {
            settingsViewModel.toggleAfrFpsCorrection(!switchAfrFpsCorrection.isChecked)
        }

        itemAfrDoubleRefresh.setOnClickListener {
            settingsViewModel.toggleAfrDoubleRefreshRate(!switchAfrDoubleRefresh.isChecked)
        }

        itemAfrSkip24.setOnClickListener {
            settingsViewModel.toggleAfrSkip24Rate(!switchAfrSkip24.isChecked)
        }

        itemAfrPause.setOnClickListener {
            settingsViewModel.cycleAfrPause()
        }

        itemAfrSkipShorts.setOnClickListener {
            settingsViewModel.toggleAfrSkipShorts(!switchAfrSkipShorts.isChecked)
        }

        settingsViewModel.av1ThroughputEnabled.observe(this) {
            findViewById<SwitchCompat>(R.id.switch_av1_throughput).isChecked = it
        }

        settingsViewModel.videoDecoderPriority.observe(this) { mode ->
            textDecoderValue.text = settingsViewModel.getDecoderValueString(mode)
            textDecoderDesc.setText(settingsViewModel.getDecoderDescResId(mode, video = true))
        }

        settingsViewModel.isTunnelingEnabled.observe(this) { switchTunneling.isChecked = it }

        settingsViewModel.isHdr10PlusEnabled.observe(this) { switchHdr10Plus.isChecked = it }

        settingsViewModel.dvMode.observe(this) { mode ->
            textDvValue.text = when (mode) {
                SettingsRepository.DV_MODE_OFF -> getString(R.string.dv_mode_off)
                SettingsRepository.DV_MODE_AUTO -> getString(R.string.dv_mode_auto)
                SettingsRepository.DV_MODE_CONVERT -> getString(R.string.dv_mode_convert)
                else -> getString(R.string.dv_mode_always)
            }
        }

        settingsViewModel.isFrameRateMatchingEnabled.observe(this) { enabled ->
            switchAfr.isChecked = enabled
            textAfrDesc.setText(settingsViewModel.getAfrDescResId(enabled))

            // Показываем под-настройки только если AFR включен
            val visibility = if (enabled) View.VISIBLE else View.GONE
            itemAfrResolution.visibility = visibility
            itemAfrFpsCorrection.visibility = visibility
            itemAfrDoubleRefresh.visibility = visibility
            itemAfrSkip24.visibility = visibility
            itemAfrPause.visibility = visibility
            itemAfrSkipShorts.visibility = visibility
        }

        settingsViewModel.isAfrResolutionSwitchEnabled.observe(this) { switchAfrResolution.isChecked = it }

        settingsViewModel.isAfrFpsCorrectionEnabled.observe(this) { switchAfrFpsCorrection.isChecked = it }

        settingsViewModel.isAfrDoubleRefreshRateEnabled.observe(this) { switchAfrDoubleRefresh.isChecked = it }

        settingsViewModel.isAfrSkip24RateEnabled.observe(this) { switchAfrSkip24.isChecked = it }

        settingsViewModel.isAfrSkipShortsEnabled.observe(this) { switchAfrSkipShorts.isChecked = it }

        settingsViewModel.afrPauseMs.observe(this) { ms ->
            textAfrPauseValue.text = if (ms == 0)
                getString(R.string.afr_pause_none)
            else
                getString(R.string.afr_pause_format, ms / 1000f)
        }
    }

    private fun bindAudio() {
        itemHdAudioIec = findViewById(R.id.item_hd_audio_iec)

        switchHdAudioIec = findViewById(R.id.switch_hd_audio_iec)

        itemSkipSilence = findViewById(R.id.item_skip_silence)

        switchSkipSilence = findViewById(R.id.switch_skip_silence)

        textSkipSilenceDesc = findViewById(R.id.text_skip_silence_desc)

        itemBoost = findViewById(R.id.item_boost)

        textBoostValue = findViewById(R.id.text_boost_value)

        itemAudioLang = findViewById(R.id.item_audio_lang)

        textAudioLangValue = findViewById(R.id.text_audio_lang_value)

        itemDownmix = findViewById(R.id.item_downmix)

        switchDownmix = findViewById(R.id.switch_downmix)

        itemDownmixConfig = findViewById(R.id.item_downmix_config)

        itemRememberAudio = findViewById(R.id.item_remember_audio)

        textRememberAudioValue = findViewById(R.id.text_remember_audio_value)

        itemAudioPriority = findViewById(R.id.item_audio_priority)

        textAudioPriorityValue = findViewById(R.id.text_audio_priority_value)

        findViewById<View>(R.id.item_audio_decoder).setOnClickListener { settingsViewModel.toggleAudioDecoderPriority() }

        itemDownmix.setOnClickListener {
            settingsViewModel.toggleStereoDownmix(!switchDownmix.isChecked)
        }

        itemDownmixConfig.setOnClickListener {
            settingsViewModel.refreshCustomMixParams()
            showAudioMixDialog()
        }

        itemHdAudioIec.setOnClickListener {
            settingsViewModel.toggleHdAudioIec(!switchHdAudioIec.isChecked)
        }

        itemSkipSilence.setOnClickListener {
            settingsViewModel.toggleSkipSilence(!switchSkipSilence.isChecked)
        }

        itemBoost.setOnClickListener { settingsViewModel.cycleLoudnessBoost() }

        itemRememberAudio.setOnClickListener {
            // Порядок пунктов совпадает с SettingsRepository.AUDIO_MEMORY_*
            val options = listOf(getString(R.string.audio_memory_off), getString(R.string.audio_memory_playlist), getString(R.string.audio_memory_all))
            showSingleChoiceDialog(getString(R.string.pref_remember_audio), options, settingsViewModel.audioTrackMemoryMode.value ?: SettingsRepository.AUDIO_MEMORY_OFF) {
                settingsViewModel.setAudioTrackMemoryMode(it)
            }
        }

        itemAudioPriority.setOnClickListener { showAudioPriorityDialog() }

        itemAudioLang.setOnClickListener {
            showLanguageSelectionDialog(getString(R.string.pref_language_audio), trackLanguages, settingsViewModel.preferredAudioLang.value ?: SettingsRepository.TRACK_DEFAULT) {
                settingsViewModel.setPreferredAudioLang(it); itemAudioLang.requestFocus()
            }
        }

        settingsViewModel.audioDecoderPriority.observe(this) { mode ->
            findViewById<TextView>(R.id.text_audio_decoder_value).text = settingsViewModel.getDecoderValueString(mode)
            findViewById<TextView>(R.id.text_audio_decoder_desc).setText(settingsViewModel.getDecoderDescResId(mode, video = false))
        }

        settingsViewModel.isHdAudioIecEnabled.observe(this) { switchHdAudioIec.isChecked = it }

        settingsViewModel.isSkipSilenceEnabled.observe(this) { enabled ->
            switchSkipSilence.isChecked = enabled
            textSkipSilenceDesc.setText(settingsViewModel.getSkipSilenceDescResId(enabled))
        }

        settingsViewModel.loudnessBoost.observe(this) { boost ->
            textBoostValue.text = if (boost == 0)
                getString(R.string.track_off)
            else
                getString(R.string.loudness_boost_format, boost / 100)
        }

        settingsViewModel.isStereoDownmixEnabled.observe(this) { enabled ->
            switchDownmix.isChecked = enabled
            itemDownmixConfig.visibility = if (enabled) View.VISIBLE else View.GONE
        }

        settingsViewModel.preferredAudioLang.observe(this) { langCode ->
            updateLangUI(textAudioLangValue, langCode)
        }

        settingsViewModel.audioTrackMemoryMode.observe(this) { mode ->
            textRememberAudioValue.text = when (mode) {
                SettingsRepository.AUDIO_MEMORY_PLAYLIST -> getString(R.string.audio_memory_playlist)
                SettingsRepository.AUDIO_MEMORY_ALL -> getString(R.string.audio_memory_all)
                else -> getString(R.string.audio_memory_off)
            }
            // Список приоритетов нужен только для запоминания между разными видео
            itemAudioPriority.isVisible = mode == SettingsRepository.AUDIO_MEMORY_ALL
        }

        settingsViewModel.audioTrackStats.observe(this) { stats ->
            textAudioPriorityValue.text = stats.size.toString()
        }
    }

    private fun bindSubtitles() {
        itemSubtitleStyle = findViewById(R.id.item_subtitle_style)

        itemSubLang = findViewById(R.id.item_sub_lang)

        textSubLangValue = findViewById(R.id.text_sub_lang_value)

        itemSubtitleAuto = findViewById(R.id.item_subtitle_auto)

        textSubtitleAutoValue = findViewById(R.id.text_subtitle_auto_value)

        itemSubtitleStyle.setOnClickListener {
            startActivity(Intent(this, SubtitleStyleActivity::class.java))
        }

        itemSubtitleAuto.setOnClickListener {
            // Порядок пунктов совпадает с SettingsRepository.SUB_AUTO_*
            val options = listOf(
                getString(R.string.sub_auto_default), getString(R.string.sub_auto_off),
                getString(R.string.sub_auto_forced), getString(R.string.sub_auto_full)
            )
            showSingleChoiceDialog(getString(R.string.pref_subtitle_auto), options, settingsViewModel.subtitleAutoMode.value ?: SettingsRepository.SUB_AUTO_DEFAULT) {
                settingsViewModel.setSubtitleAutoMode(it)
            }
        }

        itemSubLang.setOnClickListener {
            showLanguageSelectionDialog(getString(R.string.pref_sub_lang_default), trackLanguages, settingsViewModel.preferredSubLang.value ?: SettingsRepository.TRACK_DEFAULT) {
                settingsViewModel.setPreferredSubLang(it); itemSubLang.requestFocus()
            }
        }

        settingsViewModel.preferredSubLang.observe(this) { langCode ->
            updateLangUI(textSubLangValue, langCode)
        }

        settingsViewModel.subtitleAutoMode.observe(this) { mode ->
            textSubtitleAutoValue.text = when (mode) {
                SettingsRepository.SUB_AUTO_OFF -> getString(R.string.sub_auto_off)
                SettingsRepository.SUB_AUTO_FORCED -> getString(R.string.sub_auto_forced)
                SettingsRepository.SUB_AUTO_FULL -> getString(R.string.sub_auto_full)
                else -> getString(R.string.sub_auto_default)
            }
        }
    }

    private fun bindNetwork() {
        itemBufferSize = findViewById(R.id.item_buffer_size)

        textBufferSizeValue = findViewById(R.id.text_buffer_size_value)

        findViewById<View>(R.id.item_online_segment_search).setOnClickListener {
            val options = listOf(getString(R.string.skip_mode_off), getString(R.string.online_segment_on))
            showSingleChoiceDialog(getString(R.string.pref_online_segment_search), options,
                if (settingsViewModel.onlineSegmentSearch.value == true) 1 else 0) {
                settingsViewModel.setOnlineSegmentSearch(it == 1)
            }
        }

        itemBufferSize.setOnClickListener {
            val availableOptions = settingsViewModel.targetBufferOptions
            val optionsLabels = availableOptions.map {
                if (it == SettingsRepository.BUFFER_SIZE_AUTO) getString(R.string.buffer_size_auto) else getString(R.string.buffer_size_mb, it)
            }
            val currentVal = settingsViewModel.targetBufferMB.value ?: SettingsRepository.BUFFER_SIZE_AUTO
            val currentIndex = availableOptions.indexOf(currentVal).coerceAtLeast(0)

            showSingleChoiceDialog(getString(R.string.pref_buffer_size), optionsLabels, currentIndex) {
                settingsViewModel.setTargetBufferMB(availableOptions[it])
            }
        }

        settingsViewModel.onlineSegmentSearch.observe(this) { enabled ->
            findViewById<TextView>(R.id.text_online_segment_search).text =
                getString(if (enabled) R.string.online_segment_on else R.string.skip_mode_off)
        }

        settingsViewModel.targetBufferMB.observe(this) { size ->
            textBufferSizeValue.text = if (size == SettingsRepository.BUFFER_SIZE_AUTO) getString(R.string.buffer_size_auto) else getString(R.string.buffer_size_mb, size)
        }
    }

    private fun bindControl() {
        itemUpAction = findViewById(R.id.item_up_action)

        textUpActionValue = findViewById(R.id.text_up_action_value)

        itemOkAction = findViewById(R.id.item_ok_action)

        textOkActionValue = findViewById(R.id.text_ok_action_value)

        itemGestureVolume = findViewById(R.id.item_gesture_volume)

        switchGestureVolume = findViewById(R.id.switch_gesture_volume)

        itemSwipeAction = findViewById(R.id.item_swipe_action)

        textSwipeActionValue = findViewById(R.id.text_swipe_action_value)

        itemConfirmExit = findViewById(R.id.item_confirm_exit)

        switchConfirmExit = findViewById(R.id.switch_confirm_exit)

        itemBackButton = findViewById(R.id.item_back_button)

        switchBackButton = findViewById(R.id.switch_back_button)

        itemConfirmExit.setOnClickListener {
            settingsViewModel.toggleConfirmExit(!switchConfirmExit.isChecked)
        }

        itemUpAction.setOnClickListener {
            val actions = listOf(SettingsRepository.UP_ACTION_NONE, SettingsRepository.UP_ACTION_MENU, SettingsRepository.UP_ACTION_CONTROLS)
            val options = listOf(getString(R.string.pref_up_action_none), getString(R.string.pref_up_action_menu), getString(R.string.pref_up_action_controls))
            val current = settingsViewModel.upButtonAction.value ?: SettingsRepository.UP_ACTION_CONTROLS
            showSingleChoiceDialog(getString(R.string.pref_up_action), options, actions.indexOf(current).coerceAtLeast(0)) {
                settingsViewModel.setUpButtonAction(actions[it])
            }
        }

        itemOkAction.setOnClickListener {
            val options = listOf(getString(R.string.pref_ok_action_pause), getString(R.string.pref_ok_action_pause_panel), getString(R.string.pref_ok_action_panel))
            showSingleChoiceDialog(getString(R.string.pref_ok_action), options, settingsViewModel.okButtonAction.value ?: SettingsRepository.OK_ACTION_PAUSE_PANEL) {
                settingsViewModel.setOkButtonAction(it)
            }
        }

        itemGestureVolume.setOnClickListener {
            settingsViewModel.toggleVolumeBrightnessGestures(!switchGestureVolume.isChecked)
        }

        itemSwipeAction.setOnClickListener {
            val options = listOf(
                getString(R.string.swipe_action_none),
                getString(R.string.swipe_action_seek),
                getString(R.string.swipe_action_playlist),
                getString(R.string.swipe_action_exit_next)
            )
            showSingleChoiceDialog(getString(R.string.pref_swipe_horizontal), options, settingsViewModel.horizontalSwipeAction.value ?: SettingsRepository.SWIPE_PLAYLIST) {
                settingsViewModel.setHorizontalSwipeAction(it)
            }
        }

        itemBackButton.setOnClickListener {
            settingsViewModel.toggleBackButton(!switchBackButton.isChecked)
        }

        settingsViewModel.upButtonAction.observe(this) { action ->
            textUpActionValue.text = when (action) {
                SettingsRepository.UP_ACTION_MENU -> getString(R.string.pref_up_action_menu)
                SettingsRepository.UP_ACTION_CONTROLS -> getString(R.string.pref_up_action_controls)
                else -> getString(R.string.pref_up_action_none)
            }
        }

        settingsViewModel.okButtonAction.observe(this) { action ->
            textOkActionValue.text = when (action) {
                0 -> getString(R.string.pref_ok_action_pause)
                1 -> getString(R.string.pref_ok_action_pause_panel)
                else -> getString(R.string.pref_ok_action_panel)
            }
        }

        settingsViewModel.isVolumeBrightnessGestures.observe(this) { switchGestureVolume.isChecked = it }

        settingsViewModel.horizontalSwipeAction.observe(this) { action ->
            textSwipeActionValue.text = when (action) {
                SettingsRepository.SWIPE_SEEK -> getString(R.string.swipe_action_seek)
                SettingsRepository.SWIPE_PLAYLIST -> getString(R.string.swipe_action_playlist)
                SettingsRepository.SWIPE_EXIT_NEXT -> getString(R.string.swipe_action_exit_next)
                else -> getString(R.string.swipe_action_none)
            }
        }

        settingsViewModel.isBackButtonEnabled.observe(this) { switchBackButton.isChecked = it }

        settingsViewModel.isConfirmExitEnabled.observe(this) { switchConfirmExit.isChecked = it }
    }

    private fun bindApp() {
        itemExit = findViewById(R.id.item_exit)

        itemUpdate = findViewById(R.id.item_update)

        textUpdate = findViewById(R.id.text_update)

        textUpdateDesc = findViewById(R.id.text_update_desc)

        itemAppLanguage = findViewById(R.id.item_app_language)

        textAppLanguageValue = findViewById(R.id.text_app_language_value)

        itemExit.setOnClickListener { finish() }

        findViewById<View>(R.id.item_reset_settings).setOnClickListener { showResetSettingsDialog() }

        findViewById<View>(R.id.item_licenses).setOnClickListener { showLicensesDialog() }

        findViewById<View>(R.id.item_diagnostics).setOnClickListener {
            startActivity(Intent(this, DeviceInfoActivity::class.java))
        }

        if (updateViewModel.isUpdateChannelConfigured) {
            itemUpdate.setOnClickListener {
                val info = updateViewModel.updateInfo.value
                if (info != null) {
                    showUpdateDialog(info)
                } else {
                    updateViewModel.forceCheckUpdates()
                }
            }
        } else {
            itemUpdate.isClickable = false
            itemUpdate.isFocusable = false
            findViewById<View>(R.id.update_arrow).visibility = View.GONE
        }

        updateUpdateUI()

        itemAppLanguage.setOnClickListener {
            showLanguageSelectionDialog(getString(R.string.pref_app_language), appLanguageCodes, settingsViewModel.appLanguage.value ?: SettingsRepository.LANG_SYSTEM_DEFAULT) {
                settingsViewModel.setAppLanguage(it); applyAppLocale(it)
            }
        }

        settingsViewModel.appLanguage.observe(this) { langCode ->
            updateLangUI(textAppLanguageValue, langCode)
        }

        updateViewModel.updateInfo.observe(this) { updateUpdateUI() }

        updateViewModel.isCheckingUpdates.observe(this) { checking ->
            if (checking) textUpdateDesc.text = getString(R.string.update_btn_checking) else updateUpdateUI()
        }

        updateViewModel.downloadProgress.observe(this) { updateDownloadProgress(it) }
    }

    /**
     * Список приоритетов аудиодорожек: выбор дорожки открывает действия (выше, ниже, в начало, удалить).
     */
    private fun showAudioPriorityDialog() {
        val stats = settingsViewModel.audioTrackStats.value.orEmpty()
        if (stats.isEmpty()) {
            Toast.makeText(this, R.string.audio_priority_empty, Toast.LENGTH_LONG).show()
            return
        }
        val items = stats.mapIndexed { i, stat -> getString(R.string.audio_priority_item, i + 1, stat.label, stat.count) }
        showSingleChoiceDialog(getString(R.string.pref_audio_priority), items, -1) { index ->
            val actions = listOf(
                getString(R.string.audio_priority_top),
                getString(R.string.audio_priority_up),
                getString(R.string.audio_priority_down),
                getString(R.string.audio_priority_remove)
            )
            showSingleChoiceDialog(stats[index].label, actions, -1) { action ->
                when (action) {
                    0 -> settingsViewModel.moveAudioTrackStat(index, 0)
                    1 -> settingsViewModel.moveAudioTrackStat(index, index - 1)
                    2 -> settingsViewModel.moveAudioTrackStat(index, index + 1)
                    3 -> settingsViewModel.removeAudioTrackStat(index)
                }
                // Возвращаемся к обновленному списку
                showAudioPriorityDialog()
            }
        }
    }

    /** Открытые компоненты и их лицензии. Пункт открывает страницу проекта (если есть браузер). */
    private fun showLicensesDialog() {
        val dialog = Dialog(this, R.style.Theme_App_Dialog)
        dialog.setContentView(R.layout.dialog_list_choice)
        dialog.findViewById<TextView>(R.id.dialog_title).text = getString(R.string.pref_licenses)
        val recycler = dialog.findViewById<RecyclerView>(R.id.dialog_recycler_view)
        recycler.layoutManager = LinearLayoutManager(this)
        val adapter = SideMenuAdapter { item -> openLink(item.data as String) }
        recycler.adapter = adapter
        dialog.show()
        adapter.submitList(OpenSourceLicenses.components.mapIndexed { i, c ->
            // Что используется (если не весь компонент), затем лицензия и ссылка
            val license = "${c.license} · ${c.url}"
            MenuItem(id = i.toString(), title = c.name, description = c.parts?.let { "$it\n$license" } ?: license, data = c.url)
        }) {
            recycler.post { recycler.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        }
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            // На ТВ браузера часто нет: ссылка и так видна в описании пункта
            Toast.makeText(this, getString(R.string.link_no_browser, url), Toast.LENGTH_LONG).show()
        }
    }

    /** Сброс всех настроек. Фокус в подтверждении стоит на "Отмена" (первый пункт). */
    private fun showResetSettingsDialog() {
        val options = listOf(getString(R.string.cancel), getString(R.string.reset_settings_confirm))
        showSingleChoiceDialog(getString(R.string.reset_settings_title), options, -1) { index ->
            if (index != 1) return@showSingleChoiceDialog
            val repository = SettingsRepository.getInstance(this)
            val customLanguage = repository.getAppLanguage() != SettingsRepository.LANG_SYSTEM_DEFAULT
            repository.resetAllSettings()
            Toast.makeText(this, R.string.reset_settings_done, Toast.LENGTH_SHORT).show()
            // Открываем экран заново: пункты и ViewModel читают уже сброшенные значения
            startActivity(Intent(this, GlobalSettingsActivity::class.java).apply {
                putExtra("FOCUS_ITEM_ID", R.id.item_reset_settings)
                val modeId = intent.getIntExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, 0)
                if (modeId > 0) putExtra(IntentUtils.EXTRA_SETTINGS_DISPLAY_MODE, modeId)
            })
            finish()
            if (customLanguage) applyAppLocale(SettingsRepository.LANG_SYSTEM_DEFAULT)
        }
    }

    private fun availableOsdButtons(): List<String> = SettingsRepository.HIDEABLE_BUTTONS.filter {
        !isLunaTv() || it != SettingsRepository.BUTTON_PIP
    }

    private fun getControlButtonLabel(key: String): String = when (key) {
        SettingsRepository.BUTTON_SPEED -> getString(R.string.playback_speed)
        SettingsRepository.BUTTON_PIP -> getString(R.string.picture_in_picture)
        SettingsRepository.BUTTON_QUALITY -> getString(R.string.button_label_quality)
        SettingsRepository.BUTTON_AUDIO -> getString(R.string.button_label_audio)
        SettingsRepository.BUTTON_SUBTITLES -> getString(R.string.button_label_subtitles)
        else -> key
    }

    private fun showSingleChoiceDialog(title: String, items: List<String>, currentIndex: Int, onSelected: (Int) -> Unit) {
        ChoiceDialog.show(this, title, items, currentIndex, onSelected)
    }

    private fun applyAppLocale(selectedCode: String) {
        val appLocale = if (selectedCode == SettingsRepository.LANG_SYSTEM_DEFAULT) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(selectedCode)
        }
        AppCompatDelegate.setApplicationLocales(appLocale)
        // UI обновится автоматически после пересоздания Activity
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        if (!updateViewModel.isUpdateChannelConfigured) return
        updateDialog?.dismiss()

        updateDialog = Dialog(this, R.style.Theme_App_Dialog)
        updateDialog?.setContentView(R.layout.dialog_update)

        val title = updateDialog?.findViewById<TextView>(R.id.update_title)
        val desc = updateDialog?.findViewById<TextView>(R.id.update_desc)
        val btnUpdate = updateDialog?.findViewById<View>(R.id.btn_update)
        val btnCancel = updateDialog?.findViewById<View>(R.id.btn_cancel)
        val progress = updateDialog?.findViewById<ProgressBar>(R.id.update_progress)
        val status = updateDialog?.findViewById<TextView>(R.id.update_status)

        title?.text = getString(R.string.update_title, info.version)
        desc?.text = info.description

        progress?.visibility = View.GONE
        status?.visibility = View.GONE
        btnUpdate?.visibility = View.VISIBLE
        btnCancel?.visibility = View.VISIBLE

        btnUpdate?.setOnClickListener {
            updateViewModel.startUpdate()
            progress?.visibility = View.VISIBLE
            status?.visibility = View.VISIBLE
            btnUpdate.visibility = View.GONE
            btnCancel?.visibility = View.GONE
        }

        btnCancel?.setOnClickListener {
            updateDialog?.dismiss()
        }

        updateDialog?.show()
    }

    private fun updateDownloadProgress(percent: Int) {
        val progress = updateDialog?.findViewById<ProgressBar>(R.id.update_progress)
        val status = updateDialog?.findViewById<TextView>(R.id.update_status)
        progress?.progress = percent
        status?.text = getString(R.string.update_loading, percent)

        if (percent >= 100) {
            updateDialog?.dismiss()
        }
    }

    private fun updateUpdateUI() {
        val info = updateViewModel.updateInfo.value
        if (!updateViewModel.isUpdateChannelConfigured) {
            textUpdate.setText(R.string.update_channel_unconfigured)
        } else if (info != null) {
            textUpdate.text = getString(R.string.update_btn_update_fmt, info.version)
        } else {
            textUpdate.text = getString(R.string.update_btn_check)
        }
        textUpdateDesc.text = getString(R.string.update_current_version, BuildConfig.VERSION_NAME)
    }

    private fun showAudioMixDialog() {
        audioMixDialog.show(this, settingsViewModel)
    }

    private fun showLanguageSelectionDialog(
        title: String,
        languageCodes: List<String>,
        currentCode: String,
        onLanguageSelected: (String) -> Unit
    ) {
        val languageItems = languageCodes.map { langCode ->
            langCode to LocaleUtils.getFormattedLanguageName(langCode, this)
        }

        val languageNames = languageItems.map { it.second }
        val currentIndex = languageItems.indexOfFirst { it.first == currentCode }.coerceAtLeast(0)

        showSingleChoiceDialog(title, languageNames, currentIndex) { which ->
            onLanguageSelected(languageItems[which].first)
        }
    }

    private fun updateLangUI(textView: TextView, langCode: String) {
        textView.text = LocaleUtils.getFormattedLanguageName(langCode, this)
    }

    override fun onDestroy() {
        if (::navigation.isInitialized) navigation.release()
        pageInflater?.release()
        pageInflater = null
        audioMixDialog.dismiss()
        super.onDestroy()
        updateDialog?.dismiss()
    }
}
