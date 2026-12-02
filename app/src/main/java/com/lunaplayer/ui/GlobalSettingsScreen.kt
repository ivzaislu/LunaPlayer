package com.lunaplayer.ui

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import com.lunaplayer.utils.isLunaTv
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.os.LocaleListCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lunaplayer.BuildConfig
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.OpenSourceLicenses
import com.lunaplayer.logic.UpdateInfo
import com.lunaplayer.model.MenuItem
import com.lunaplayer.model.PlaybackSpeed
import com.lunaplayer.model.ResizeMode
import com.lunaplayer.model.AspectRatioMode
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.decoder.av1.Dav1dLibrary
import com.lunaplayer.player.DoviBridge
import com.lunaplayer.ui.adapter.SideMenuAdapter
import com.lunaplayer.ui.controller.AudioMixDialogController
import com.lunaplayer.ui.controller.SettingsNavigationController
import com.lunaplayer.ui.controller.SettingsPageInflater
import com.lunaplayer.utils.LocaleUtils
import com.lunaplayer.viewmodel.GlobalSettingsViewModel
import com.lunaplayer.viewmodel.UpdateViewModel

/** Settings UI bound to an explicit root and lifecycle, independent of the window that hosts it. */
internal class GlobalSettingsScreen(
    private val host: AppCompatActivity,
    private val root: View,
    private val owner: LifecycleOwner,
    private val pageInflater: SettingsPageInflater,
    private val openedAt: Long,
    settingsModel: () -> GlobalSettingsViewModel,
    updateModel: () -> UpdateViewModel,
    private val onClose: () -> Unit,
    private val onReset: () -> Unit,
    private val onLocaleChanging: () -> Unit = {}
) {
    private lateinit var navigation: SettingsNavigationController
    private val settingsModelDelegate = lazy(settingsModel)
    private val settingsViewModel by settingsModelDelegate
    private val updateModelDelegate = lazy(updateModel)
    private val updateViewModel by updateModelDelegate

    // The updater may launch an installer. Preserve the old close/cancel lifecycle
    // if a configured updater has been opened instead of retaining its model hidden.
    val canRetain: Boolean
        get() = !updateModelDelegate.isInitialized() || !updateViewModel.isUpdateChannelConfigured

    private fun <T : View> findViewById(id: Int): T = requireNotNull(root.findViewById<T>(id))
    private fun getString(id: Int, vararg args: Any): String =
        if (args.isEmpty()) host.getString(id) else host.getString(id, *args)

    private var updateDialog: Dialog? = null
    private var choiceDialog: Dialog? = null
    private var licensesDialog: Dialog? = null
    private var clearingImageCache = false
    private val audioMixDialog = AudioMixDialogController()

    // UI Elements (lateinit, так как они инициализируются в bindViews)
    private lateinit var itemSubtitleStyle: LinearLayout
    private lateinit var btnClose: ImageButton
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

    fun setup(savedInstanceState: Bundle?, focusItemId: Int) {
        bindShell()
        navigation = SettingsNavigationController(
            activity = host,
            inflatePage = pageInflater::inflate,
            root = root,
            openedAt = openedAt,
            onPageCreated = ::bindPage
        )
        navigation.setup(savedInstanceState, focusItemId)
        navigation.handleInitialFocus(focusItemId, ::onInitialFocus)
        navigation.startTrackingFocus()
    }

    private fun onInitialFocus(itemId: Int) {
        if (itemId == R.id.item_update && updateViewModel.isUpdateChannelConfigured) {
            val info = updateViewModel.updateInfo.value
            if (info != null) showUpdateDialog(info)
            else updateViewModel.forceCheckUpdates()
        }
    }

    fun refreshValues() {
        if (settingsModelDelegate.isInitialized()) settingsViewModel.refreshInitializedValues()
    }

    fun reopen(openedAt: Long, focusItemId: Int) {
        navigation.resumePresentation(openedAt, focusItemId, ::onInitialFocus)
    }

    fun hide() {
        if (::navigation.isInitialized) navigation.suspendPresentation()
        dismissDialogs()
    }

    fun saveState(outState: Bundle) {
        if (::navigation.isInitialized) navigation.saveState(outState)
    }

    fun handleBack(): Boolean = ::navigation.isInitialized && navigation.handleBack()

    fun handleKey(event: KeyEvent): Boolean = ::navigation.isInitialized && navigation.handleKey(event)

    /** Слушатели и наблюдатели подключаются один раз при первом создании страницы. */
    private fun bindPage(sectionId: Int) {
        when (sectionId) {
            R.id.section_playback -> bindPlayback()
            R.id.section_ui -> bindUi()
            R.id.section_video -> bindVideo()
            R.id.section_audio -> bindAudio()
            R.id.section_subtitles -> bindSubtitles()
            R.id.section_control -> bindControl()
            R.id.section_app -> bindApp()
        }
    }

    private fun bindShell() {
        btnClose = findViewById(R.id.btn_close)

        btnClose.setOnClickListener { onClose() }

        var crashCounter = 0

        findViewById<TextView>(R.id.settings_header).setOnClickListener {
            crashCounter++
            if (crashCounter >= 5) {
                throw RuntimeException("Test Crash: This is a simulated exception!")
            }
        }
    }

    private fun bindPlayback() {
        bindBuffering()
        itemAutoPip = findViewById(R.id.item_auto_pip)

        itemAutoPip.isVisible = !host.isLunaTv() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            host.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
        findViewById<View>(R.id.group_auto_pip).isVisible = itemAutoPip.isVisible

        switchAutoPip = findViewById(R.id.switch_auto_pip)

        itemDefaultSpeed = findViewById(R.id.item_default_speed)

        textDefaultSpeedValue = findViewById(R.id.text_default_speed_value)

        itemResumeAction = findViewById(R.id.item_resume_mode)

        textResumeActionValue = findViewById(R.id.text_resume_mode_value)

        itemExternalPosition = findViewById(R.id.item_external_position)

        textExternalPositionValue = findViewById(R.id.text_external_position_value)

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

        findViewById<View>(R.id.item_skip_intro_mode).setOnClickListener {
            val options = listOf(R.string.skip_mode_off, R.string.skip_mode_manual, R.string.skip_mode_auto)
                .map { getString(it) }
            showSingleChoiceDialog(getString(R.string.pref_skip_segments), options,
                settingsViewModel.segmentSkipMode.value ?: SettingsRepository.SEGMENT_SKIP_MANUAL) {
                settingsViewModel.setSegmentSkipMode(it)
            }
        }

        val autoAdvance = findViewById<SwitchCompat>(R.id.switch_auto_advance)
        val episodePreload = findViewById<SwitchCompat>(R.id.switch_episode_preload)
        findViewById<View>(R.id.item_auto_advance).setOnClickListener {
            settingsViewModel.setAutoAdvance(!autoAdvance.isChecked)
        }
        findViewById<View>(R.id.item_episode_preload).setOnClickListener {
            settingsViewModel.setEpisodePreload(!episodePreload.isChecked)
        }
        settingsViewModel.autoAdvance.observe(owner) { autoAdvance.isChecked = it }
        settingsViewModel.episodePreload.observe(owner) { episodePreload.isChecked = it }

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

        findViewById<View>(R.id.item_online_segment_search).setOnClickListener {
            val options = listOf(getString(R.string.skip_mode_off), getString(R.string.online_segment_on))
            showSingleChoiceDialog(getString(R.string.pref_online_segment_search), options,
                if (settingsViewModel.onlineSegmentSearch.value == true) 1 else 0) {
                settingsViewModel.setOnlineSegmentSearch(it == 1)
            }
        }

        settingsViewModel.onlineSegmentSearch.observe(owner) { enabled ->
            findViewById<TextView>(R.id.text_online_segment_search).text =
                getString(if (enabled) R.string.online_segment_on else R.string.skip_mode_off)
        }

        settingsViewModel.isAutoPipEnabled.observe(owner) { switchAutoPip.isChecked = it }

        settingsViewModel.defaultPlaybackSpeed.observe(owner) { textDefaultSpeedValue.text = PlaybackSpeed.label(it) }

        fun skipModeLabel(mode: Int): String = getString(when (mode) {
            SettingsRepository.SEGMENT_SKIP_OFF -> R.string.skip_mode_off
            SettingsRepository.SEGMENT_SKIP_AUTO -> R.string.skip_mode_auto
            else -> R.string.skip_mode_manual
        })

        settingsViewModel.segmentSkipMode.observe(owner) {
            findViewById<TextView>(R.id.text_skip_intro_mode).text = skipModeLabel(it)
        }

        settingsViewModel.resumeModeAction.observe(owner) { action ->
            textResumeActionValue.text = when (action) {
                SettingsRepository.RESUME_NEVER -> getString(R.string.resume_mode_never)
                SettingsRepository.RESUME_ALWAYS -> getString(R.string.resume_mode_always)
                else -> getString(R.string.resume_mode_ask)
            }
        }

        settingsViewModel.externalPositionMode.observe(owner) { mode ->
            textExternalPositionValue.text = if (mode == SettingsRepository.EXTERNAL_POSITION_ASK)
                getString(R.string.external_position_ask) else getString(R.string.external_position_apply)
        }

    }

    private fun bindUi() {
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

        itemShowIndex.setOnClickListener {
            settingsViewModel.toggleShowPlaylistIndex(!switchShowIndex.isChecked)
        }

        itemShowClock.setOnClickListener {
            val values = listOf(SettingsRepository.CLOCK_OFF, 0, 20, 40, 60, 80)
            val labels = values.map { if (it == SettingsRepository.CLOCK_OFF) getString(R.string.track_off)
                else getString(R.string.percentage_int_format, it) }
            showSingleChoiceDialog(getString(R.string.pref_show_clock), labels,
                values.indexOf(settingsViewModel.clockTransparency.value ?: SettingsRepository.CLOCK_OFF)) {
                settingsViewModel.setClockTransparency(values[it])
            }
        }

        itemControlButtons.setOnClickListener {
            val keys = availableOsdButtons()
            val hidden = settingsViewModel.hiddenControlButtons.value ?: emptySet()
            val checked = BooleanArray(keys.size) { keys[it] !in hidden }
            choiceDialog = ChoiceDialog.showMulti(host, getString(R.string.pref_control_buttons), keys.map { getControlButtonLabel(it) }, checked) { visible ->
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

        val dimDelayRow = findViewById<View>(R.id.item_pause_dim_delay)
        itemPauseDim.setOnClickListener {
            val values = (0..100 step 10).toList()
            val labels = values.map { if (it == 0) getString(R.string.track_off)
                else getString(R.string.percentage_int_format, it) }
            showSingleChoiceDialog(getString(R.string.pref_pause_dim), labels,
                values.indexOf(settingsViewModel.pauseDimLevel.value ?: 60)) {
                settingsViewModel.setPauseDimLevel(values[it])
            }
        }
        fun secondsLabel(seconds: Int): String =
            if (seconds == 0) getString(R.string.osd_hide_manual) else getString(R.string.interface_seconds, seconds)
        findViewById<View>(R.id.item_osd_timeout).setOnClickListener {
            val values = SettingsRepository.OSD_TIMEOUT_OPTIONS
            showSingleChoiceDialog(getString(R.string.pref_osd_timeout), values.map(::secondsLabel),
                values.indexOf(settingsViewModel.osdTimeoutSeconds.value ?: SettingsRepository.DEFAULT_OSD_TIMEOUT)) {
                settingsViewModel.setOsdTimeoutSeconds(values[it])
            }
        }
        dimDelayRow.setOnClickListener {
            val values = SettingsRepository.PAUSE_DIM_DELAY_OPTIONS
            showSingleChoiceDialog(getString(R.string.pref_pause_dim_delay), values.map(::secondsLabel),
                values.indexOf(settingsViewModel.pauseDimDelaySeconds.value ?: SettingsRepository.DEFAULT_PAUSE_DIM_DELAY)) {
                settingsViewModel.setPauseDimDelaySeconds(values[it])
            }
        }
        settingsViewModel.osdTimeoutSeconds.observe(owner) {
            findViewById<TextView>(R.id.text_osd_timeout_value).text = secondsLabel(it)
        }
        settingsViewModel.pauseDimDelaySeconds.observe(owner) {
            findViewById<TextView>(R.id.text_pause_dim_delay_value).text = secondsLabel(it)
        }

        settingsViewModel.hiddenControlButtons.observe(owner) { hidden ->
            val keys = availableOsdButtons()
            val total = keys.size
            val visible = keys.count { it !in hidden }
            textControlButtonsValue.text = getString(R.string.pref_control_buttons_value, visible, total)
        }

        settingsViewModel.isShowPlaylistIndexEnabled.observe(owner) { switchShowIndex.isChecked = it }

        settingsViewModel.clockTransparency.observe(owner) { transparency ->
            textShowClockValue.text = if (transparency == SettingsRepository.CLOCK_OFF) getString(R.string.track_off) else getString(R.string.percentage_int_format, transparency)
        }

        settingsViewModel.pauseDimLevel.observe(owner) { level ->
            textPauseDimValue.text = if (level == 0) getString(R.string.track_off) else getString(R.string.percentage_int_format, level)
            dimDelayRow.isVisible = level > 0
        }

        settingsViewModel.isShowInfoOnTrackChange.observe(owner) { switchTrackChangeInfo.isChecked = it }

        settingsViewModel.bufferDisplayMode.observe(owner) { mode ->
            textBufferDisplayValue.text = when (mode) {
                SettingsRepository.BUFFER_DISPLAY_PANEL -> getString(R.string.buffer_panel)
                SettingsRepository.BUFFER_DISPLAY_CLOCK -> getString(R.string.buffer_clock)
                else -> getString(R.string.buffer_off)
            }
        }
    }

    private fun bindVideo() {
        itemRememberZoom = findViewById(R.id.item_remember_zoom)

        switchRememberZoom = findViewById(R.id.switch_remember_zoom)

        itemRememberZoom.setOnClickListener {
            settingsViewModel.toggleRememberZoom(!switchRememberZoom.isChecked)
        }

        settingsViewModel.isRememberZoomEnabled.observe(owner) { switchRememberZoom.isChecked = it }

        fun resizeLabel(mode: ResizeMode): String = getString(when (mode) {
            ResizeMode.FIT -> R.string.resize_mode_fit
            ResizeMode.ZOOM -> R.string.resize_mode_zoom
            ResizeMode.SCALE -> R.string.resize_mode_scale
            ResizeMode.FILL -> R.string.resize_mode_fill
        })
        fun aspectLabel(mode: AspectRatioMode): String = mode.label ?: getString(R.string.aspect_ratio_auto)
        findViewById<View>(R.id.item_default_resize_mode).setOnClickListener {
            val modes = ResizeMode.entries
            showSingleChoiceDialog(getString(R.string.pref_default_resize_mode), modes.map(::resizeLabel),
                modes.indexOf(settingsViewModel.defaultResizeMode.value ?: ResizeMode.FIT)) {
                settingsViewModel.setDefaultResizeMode(modes[it])
            }
        }
        findViewById<View>(R.id.item_default_aspect_ratio).setOnClickListener {
            val modes = AspectRatioMode.entries
            showSingleChoiceDialog(getString(R.string.pref_default_aspect_ratio), modes.map(::aspectLabel),
                modes.indexOf(settingsViewModel.defaultAspectRatio.value ?: AspectRatioMode.AUTO)) {
                settingsViewModel.setDefaultAspectRatio(modes[it])
            }
        }
        findViewById<View>(R.id.item_default_zoom_scale).setOnClickListener {
            val current = settingsViewModel.defaultZoomScale.value ?: 115
            val values = ((100..200 step 5).toList() + current).distinct().sorted()
            showSingleChoiceDialog(getString(R.string.pref_default_zoom_scale),
                values.map { getString(R.string.percentage_int_format, it) }, values.indexOf(current)) {
                settingsViewModel.setDefaultZoomScale(values[it])
            }
        }
        val statsSwitch = findViewById<SwitchCompat>(R.id.switch_video_statistics)
        findViewById<View>(R.id.item_video_statistics).setOnClickListener {
            settingsViewModel.setVideoStatisticsEnabled(!statsSwitch.isChecked)
        }
        settingsViewModel.defaultResizeMode.observe(owner) {
            findViewById<TextView>(R.id.text_default_resize_mode_value).text = resizeLabel(it)
        }
        settingsViewModel.defaultAspectRatio.observe(owner) {
            findViewById<TextView>(R.id.text_default_aspect_ratio_value).text = aspectLabel(it)
        }
        settingsViewModel.defaultZoomScale.observe(owner) {
            findViewById<TextView>(R.id.text_default_zoom_scale_value).text = getString(R.string.percentage_int_format, it)
        }
        settingsViewModel.videoStatisticsEnabled.observe(owner) { statsSwitch.isChecked = it }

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

        val dav1dAvailable = runCatching { Dav1dLibrary.isAvailable() }.getOrDefault(false)
        val av1Modes = listOf(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF,
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        itemDecoder.setOnClickListener {
            val current = settingsViewModel.videoDecoderPriority.value ?: DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            showSingleChoiceDialog(getString(R.string.pref_video_decoder),
                av1Modes.map { getString(settingsViewModel.getAv1DecoderLabelResId(it)) }, av1Modes.indexOf(current)) {
                settingsViewModel.setVideoDecoderPriority(av1Modes[it])
            }
        }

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
            val values = (0..5000 step 1000).toList()
            val options = values.map { if (it == 0) getString(R.string.afr_pause_none)
                else getString(R.string.afr_pause_format, it / 1000f) }
            showSingleChoiceDialog(getString(R.string.pref_afr_pause), options,
                values.indexOf(settingsViewModel.afrPauseMs.value ?: 2000)) {
                settingsViewModel.setAfrPause(values[it])
            }
        }

        itemAfrSkipShorts.setOnClickListener {
            settingsViewModel.toggleAfrSkipShorts(!switchAfrSkipShorts.isChecked)
        }

        settingsViewModel.av1ThroughputEnabled.observe(owner) {
            findViewById<SwitchCompat>(R.id.switch_av1_throughput).isChecked = it
        }

        settingsViewModel.videoDecoderPriority.observe(owner) { mode ->
            val effectiveMode = if (dav1dAvailable) mode else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
            textDecoderValue.setText(settingsViewModel.getAv1DecoderLabelResId(effectiveMode))
            textDecoderDesc.setText(settingsViewModel.getDecoderDescResId(effectiveMode, video = true))
            itemDecoder.isEnabled = dav1dAvailable
            findViewById<View>(R.id.item_av1_throughput).isVisible =
                dav1dAvailable && mode != DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
        }

        settingsViewModel.isTunnelingEnabled.observe(owner) { switchTunneling.isChecked = it }

        settingsViewModel.isHdr10PlusEnabled.observe(owner) { switchHdr10Plus.isChecked = it }

        settingsViewModel.dvMode.observe(owner) { mode ->
            textDvValue.text = when (mode) {
                SettingsRepository.DV_MODE_OFF -> getString(R.string.dv_mode_off)
                SettingsRepository.DV_MODE_AUTO -> getString(R.string.dv_mode_auto)
                SettingsRepository.DV_MODE_CONVERT -> getString(if (DoviBridge.isAvailable()) R.string.dv_mode_convert else R.string.dv_mode_auto)
                else -> getString(R.string.dv_mode_always)
            }
        }

        settingsViewModel.isFrameRateMatchingEnabled.observe(owner) { enabled ->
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

        settingsViewModel.isAfrResolutionSwitchEnabled.observe(owner) { switchAfrResolution.isChecked = it }

        settingsViewModel.isAfrFpsCorrectionEnabled.observe(owner) { switchAfrFpsCorrection.isChecked = it }

        settingsViewModel.isAfrDoubleRefreshRateEnabled.observe(owner) { switchAfrDoubleRefresh.isChecked = it }

        settingsViewModel.isAfrSkip24RateEnabled.observe(owner) { switchAfrSkip24.isChecked = it }

        settingsViewModel.isAfrSkipShortsEnabled.observe(owner) { switchAfrSkipShorts.isChecked = it }

        settingsViewModel.afrPauseMs.observe(owner) { ms ->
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

        val decoderModes = listOf(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF,
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON, DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        val decoderValue = findViewById<TextView>(R.id.text_audio_decoder_value)
        val decoderDesc = findViewById<TextView>(R.id.text_audio_decoder_desc)
        findViewById<View>(R.id.item_audio_decoder).setOnClickListener {
            val current = settingsViewModel.audioDecoderPriority.value ?: DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            showSingleChoiceDialog(getString(R.string.pref_audio_decoder),
                decoderModes.map { mode ->
                    getString(settingsViewModel.getAudioDecoderLabelResId(mode)) + "\n" +
                        getString(settingsViewModel.getDecoderDescResId(mode, video = false))
                }, decoderModes.indexOf(current)) { settingsViewModel.setAudioDecoderPriority(decoderModes[it]) }
        }

        val dubMemorySwitch = findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switch_just_plus_dub_memory)
        findViewById<View>(R.id.item_just_plus_dub_memory).setOnClickListener {
            settingsViewModel.setJustPlusDubMemoryEnabled(!dubMemorySwitch.isChecked)
        }
        settingsViewModel.justPlusDubMemoryEnabled.observe(owner) { dubMemorySwitch.isChecked = it }

        findViewById<View>(R.id.item_clear_audio_memory).setOnClickListener {
            showSingleChoiceDialog(getString(R.string.pref_clear_audio_memory),
                listOf(getString(R.string.cancel), getString(R.string.clear_audio_memory_confirm)), -1) { index ->
                if (index == 1) {
                    settingsViewModel.clearAudioMemory()
                    Toast.makeText(host, R.string.clear_audio_memory_done, Toast.LENGTH_SHORT).show()
                }
            }
        }

        val levelingSwitch = findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switch_sound_leveling)
        findViewById<View>(R.id.item_sound_leveling).setOnClickListener {
            settingsViewModel.setSoundLevelingEnabled(!levelingSwitch.isChecked)
        }
        settingsViewModel.soundLevelingEnabled.observe(owner) { levelingSwitch.isChecked = it }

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

        itemBoost.setOnClickListener {
            val current = settingsViewModel.loudnessBoost.value ?: 0
            val values = ((0..1000 step 200).toList() + current).distinct().sorted()
            showSingleChoiceDialog(getString(R.string.pref_audio_boost),
                values.map { if (it == 0) getString(R.string.track_off) else getString(R.string.loudness_boost_format, it / 100) },
                values.indexOf(current)) { settingsViewModel.setLoudnessBoost(values[it]) }
        }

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

        settingsViewModel.audioDecoderPriority.observe(owner) { mode ->
            decoderValue.setText(settingsViewModel.getAudioDecoderLabelResId(mode))
            decoderDesc.setText(settingsViewModel.getDecoderDescResId(mode, video = false))
        }

        settingsViewModel.isHdAudioIecEnabled.observe(owner) { switchHdAudioIec.isChecked = it }

        settingsViewModel.isSkipSilenceEnabled.observe(owner) { enabled ->
            switchSkipSilence.isChecked = enabled
            textSkipSilenceDesc.setText(settingsViewModel.getSkipSilenceDescResId(enabled))
        }

        settingsViewModel.loudnessBoost.observe(owner) { boost ->
            textBoostValue.text = if (boost == 0)
                getString(R.string.track_off)
            else
                getString(R.string.loudness_boost_format, boost / 100)
        }

        settingsViewModel.isStereoDownmixEnabled.observe(owner) { enabled ->
            switchDownmix.isChecked = enabled
            itemDownmixConfig.visibility = if (enabled) View.VISIBLE else View.GONE
        }

        settingsViewModel.preferredAudioLang.observe(owner) { langCode ->
            updateLangUI(textAudioLangValue, langCode)
        }

        settingsViewModel.audioTrackMemoryMode.observe(owner) { mode ->
            textRememberAudioValue.text = when (mode) {
                SettingsRepository.AUDIO_MEMORY_PLAYLIST -> getString(R.string.audio_memory_playlist)
                SettingsRepository.AUDIO_MEMORY_ALL -> getString(R.string.audio_memory_all)
                else -> getString(R.string.audio_memory_off)
            }
            // Список приоритетов нужен только для запоминания между разными видео
            itemAudioPriority.isVisible = mode == SettingsRepository.AUDIO_MEMORY_ALL
        }

        settingsViewModel.audioTrackStats.observe(owner) { stats ->
            textAudioPriorityValue.text = stats.size.toString()
        }
    }

    private fun bindSubtitles() {
        itemSubtitleStyle = findViewById(R.id.item_subtitle_style)

        itemSubLang = findViewById(R.id.item_sub_lang)

        textSubLangValue = findViewById(R.id.text_sub_lang_value)

        itemSubtitleAuto = findViewById(R.id.item_subtitle_auto)

        textSubtitleAutoValue = findViewById(R.id.text_subtitle_auto_value)

        val memorySwitch = findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switch_subtitle_memory)
        val strictSwitch = findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switch_subtitle_strict_language)
        findViewById<View>(R.id.item_subtitle_memory).setOnClickListener {
            settingsViewModel.setSubtitleMemoryEnabled(!memorySwitch.isChecked)
        }
        findViewById<View>(R.id.item_subtitle_strict_language).setOnClickListener {
            settingsViewModel.setStrictSubtitleLanguageEnabled(!strictSwitch.isChecked)
        }
        settingsViewModel.subtitleMemoryEnabled.observe(owner) { memorySwitch.isChecked = it }
        settingsViewModel.strictSubtitleLanguageEnabled.observe(owner) { strictSwitch.isChecked = it }

        itemSubtitleStyle.setOnClickListener {
            host.startActivity(Intent(host, SubtitleStyleActivity::class.java))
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

        settingsViewModel.preferredSubLang.observe(owner) { langCode ->
            updateLangUI(textSubLangValue, langCode)
        }

        settingsViewModel.subtitleAutoMode.observe(owner) { mode ->
            textSubtitleAutoValue.text = when (mode) {
                SettingsRepository.SUB_AUTO_OFF -> getString(R.string.sub_auto_off)
                SettingsRepository.SUB_AUTO_FORCED -> getString(R.string.sub_auto_forced)
                SettingsRepository.SUB_AUTO_FULL -> getString(R.string.sub_auto_full)
                else -> getString(R.string.sub_auto_default)
            }
        }
    }

    private fun bindBuffering() {
        itemBufferSize = findViewById(R.id.item_buffer_size)
        textBufferSizeValue = findViewById(R.id.text_buffer_size_value)
        val modeRow = findViewById<View>(R.id.item_buffer_mode)
        val modeValue = findViewById<TextView>(R.id.text_buffer_mode_value)
        val manualSizes = settingsViewModel.targetBufferOptions.filter { it > 0 }
        val limit = settingsViewModel.repository.getBufferLimitMB()
        findViewById<TextView>(R.id.text_buffer_limit).text =
            getString(R.string.buffer_limit_mb, limit)

        fun chooseSize() {
            if (manualSizes.isEmpty()) return
            val current = settingsViewModel.targetBufferMB.value ?: SettingsRepository.BUFFER_SIZE_AUTO
            val selected = manualSizes.indexOf(current).takeIf { it >= 0 }
                ?: manualSizes.indexOfLast { it <= 128 }.coerceAtLeast(0)
            showSingleChoiceDialog(getString(R.string.pref_buffer_size),
                manualSizes.map { getString(R.string.buffer_size_mb, it) }, selected) {
                settingsViewModel.setTargetBufferMB(manualSizes[it])
            }
        }

        modeRow.setOnClickListener {
            val current = settingsViewModel.targetBufferMB.value ?: SettingsRepository.BUFFER_SIZE_AUTO
            val options = listOf(getString(R.string.buffer_mode_auto), getString(R.string.buffer_mode_manual))
            showSingleChoiceDialog(getString(R.string.pref_buffer_mode), options, if (current > 0) 1 else 0) {
                if (it == 0) settingsViewModel.setTargetBufferMB(SettingsRepository.BUFFER_SIZE_AUTO)
                else if (current <= 0) chooseSize()
            }
        }
        itemBufferSize.setOnClickListener { chooseSize() }
        settingsViewModel.targetBufferMB.observe(owner) { size ->
            modeValue.setText(if (size > 0) R.string.buffer_mode_manual else R.string.buffer_mode_auto)
            itemBufferSize.isVisible = size > 0
            textBufferSizeValue.text = if (size > 0) getString(R.string.buffer_size_mb, size) else ""
        }
    }

    private fun bindRemoteSeekSettings() {
        val downLabels = listOf(R.string.down_action_controls, R.string.down_action_playlist, R.string.down_action_menu)
        findViewById<View>(R.id.item_down_action).setOnClickListener {
            showSingleChoiceDialog(getString(R.string.pref_down_action), downLabels.map { getString(it) },
                settingsViewModel.downButtonAction.value ?: SettingsRepository.DOWN_ACTION_CONTROLS) {
                settingsViewModel.setDownButtonAction(it)
            }
        }
        settingsViewModel.downButtonAction.observe(owner) { action ->
            findViewById<TextView>(R.id.text_down_action_value).setText(downLabels[action])
        }

        fun bindStep(itemId: Int, valueId: Int, title: Int, state: androidx.lifecycle.LiveData<Int>, set: (Int) -> Unit) {
            val values = SettingsRepository.SEEK_STEP_OPTIONS
            findViewById<View>(itemId).setOnClickListener {
                showSingleChoiceDialog(getString(title), values.map { getString(R.string.interface_seconds, it) },
                    values.indexOf(state.value ?: SettingsRepository.DEFAULT_SEEK_STEP)) { set(values[it]) }
            }
            state.observe(owner) { findViewById<TextView>(valueId).text = getString(R.string.interface_seconds, it) }
        }
        bindStep(R.id.item_seek_back, R.id.text_seek_back_value, R.string.pref_seek_back,
            settingsViewModel.seekBackSeconds, settingsViewModel::setSeekBackSeconds)
        bindStep(R.id.item_seek_forward, R.id.text_seek_forward_value, R.string.pref_seek_forward,
            settingsViewModel.seekForwardSeconds, settingsViewModel::setSeekForwardSeconds)

        findViewById<View>(R.id.item_arrow_seek_mode).setOnClickListener {
            showSingleChoiceDialog(getString(R.string.pref_arrow_seek_mode),
                listOf(getString(R.string.arrow_seek_adaptive), getString(R.string.arrow_seek_fixed)),
                if (settingsViewModel.adaptiveSeekEnabled.value != false) 0 else 1) {
                settingsViewModel.setAdaptiveSeekEnabled(it == 0)
            }
        }
        settingsViewModel.adaptiveSeekEnabled.observe(owner) { adaptive ->
            findViewById<TextView>(R.id.text_arrow_seek_mode_value).setText(
                if (adaptive) R.string.arrow_seek_adaptive else R.string.arrow_seek_fixed)
        }

        val acceleration = findViewById<SwitchCompat>(R.id.switch_seek_acceleration)
        findViewById<View>(R.id.item_seek_acceleration).setOnClickListener {
            settingsViewModel.setSeekAccelerationEnabled(!acceleration.isChecked)
        }
        settingsViewModel.seekAccelerationEnabled.observe(owner) { acceleration.isChecked = it }

        val firstArrow = findViewById<SwitchCompat>(R.id.switch_seek_first_arrow)
        findViewById<View>(R.id.item_seek_first_arrow).setOnClickListener {
            settingsViewModel.setSeekOnFirstArrowEnabled(!firstArrow.isChecked)
        }
        settingsViewModel.seekOnFirstArrowEnabled.observe(owner) { firstArrow.isChecked = it }
    }

    private fun bindControl() {
        bindRemoteSeekSettings()
        val hasTouch = host.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
        for (id in listOf(R.id.group_touch_controls, R.id.item_swipe_action,
            R.id.item_gesture_volume, R.id.item_back_button)) {
            findViewById<View>(id).isVisible = hasTouch
        }
        itemLiveMode = findViewById(R.id.item_live_mode)
        switchLiveMode = findViewById(R.id.switch_live_mode)
        itemLiveMode.setOnClickListener { settingsViewModel.toggleLiveMode(!switchLiveMode.isChecked) }
        settingsViewModel.isLiveModeEnabled.observe(owner) { switchLiveMode.isChecked = it }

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

        settingsViewModel.upButtonAction.observe(owner) { action ->
            textUpActionValue.text = when (action) {
                SettingsRepository.UP_ACTION_MENU -> getString(R.string.pref_up_action_menu)
                SettingsRepository.UP_ACTION_CONTROLS -> getString(R.string.pref_up_action_controls)
                else -> getString(R.string.pref_up_action_none)
            }
        }

        settingsViewModel.okButtonAction.observe(owner) { action ->
            textOkActionValue.text = when (action) {
                0 -> getString(R.string.pref_ok_action_pause)
                1 -> getString(R.string.pref_ok_action_pause_panel)
                else -> getString(R.string.pref_ok_action_panel)
            }
        }

        settingsViewModel.isVolumeBrightnessGestures.observe(owner) { switchGestureVolume.isChecked = it }

        settingsViewModel.horizontalSwipeAction.observe(owner) { action ->
            textSwipeActionValue.text = when (action) {
                SettingsRepository.SWIPE_SEEK -> getString(R.string.swipe_action_seek)
                SettingsRepository.SWIPE_PLAYLIST -> getString(R.string.swipe_action_playlist)
                SettingsRepository.SWIPE_EXIT_NEXT -> getString(R.string.swipe_action_exit_next)
                else -> getString(R.string.swipe_action_none)
            }
        }

        settingsViewModel.isBackButtonEnabled.observe(owner) { switchBackButton.isChecked = it }

        settingsViewModel.isConfirmExitEnabled.observe(owner) { switchConfirmExit.isChecked = it }
    }

    private fun bindApp() {
        itemUpdate = findViewById(R.id.item_update)

        textUpdate = findViewById(R.id.text_update)

        textUpdateDesc = findViewById(R.id.text_update_desc)

        itemAppLanguage = findViewById(R.id.item_app_language)

        textAppLanguageValue = findViewById(R.id.text_app_language_value)

        findViewById<View>(R.id.item_reset_settings).setOnClickListener { showResetSettingsDialog() }

        findViewById<TextView>(R.id.text_app_version).text =
            getString(R.string.update_current_version, BuildConfig.VERSION_NAME)
        findViewById<View>(R.id.item_about).setOnClickListener { showLicensesDialog() }
        findViewById<View>(R.id.item_clear_history).setOnClickListener {
            showSingleChoiceDialog(getString(R.string.clear_history_title),
                listOf(getString(R.string.cancel), getString(R.string.maintenance_clear)), -1) { index ->
                if (index == 1) {
                    SettingsRepository.getInstance(host.applicationContext).clearWatchHistory()
                    Toast.makeText(host, R.string.clear_history_done, Toast.LENGTH_SHORT).show()
                }
            }
        }
        findViewById<View>(R.id.item_clear_cache).setOnClickListener {
            if (!clearingImageCache) {
                showSingleChoiceDialog(getString(R.string.clear_cache_title),
                    listOf(getString(R.string.cancel), getString(R.string.maintenance_clear)), -1) { index ->
                    if (index == 1) clearImageCache()
                }
            }
        }

        findViewById<View>(R.id.item_diagnostics).setOnClickListener {
            host.startActivity(Intent(host, DeviceInfoActivity::class.java))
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

        settingsViewModel.appLanguage.observe(owner) { langCode ->
            updateLangUI(textAppLanguageValue, langCode)
        }

        updateViewModel.updateInfo.observe(owner) { updateUpdateUI() }

        updateViewModel.isCheckingUpdates.observe(owner) { checking ->
            if (checking) textUpdateDesc.text = getString(R.string.update_btn_checking) else updateUpdateUI()
        }

        updateViewModel.downloadProgress.observe(owner) { updateDownloadProgress(it) }
    }

    /**
     * Список приоритетов аудиодорожек: выбор дорожки открывает действия (выше, ниже, в начало, удалить).
     */
    private fun showAudioPriorityDialog() {
        val stats = settingsViewModel.audioTrackStats.value.orEmpty()
        if (stats.isEmpty()) {
            Toast.makeText(host, R.string.audio_priority_empty, Toast.LENGTH_LONG).show()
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

    /** Clear only Coil's disk cache using its own API, never active media or updater files. */
    private fun clearImageCache() {
        if (clearingImageCache) return
        clearingImageCache = true
        val app = host.applicationContext
        owner.lifecycleScope.launch {
            try {
                val cleared = withContext(Dispatchers.IO) {
                    runCatching { app.imageLoader.diskCache?.clear() }.isSuccess
                }
                Toast.makeText(host, if (cleared) R.string.clear_cache_done else R.string.clear_cache_failed,
                    Toast.LENGTH_SHORT).show()
            } finally {
                clearingImageCache = false
            }
        }
    }

    /** Legal notices remain accessible through the version/about card. */
    private fun showLicensesDialog() {
        licensesDialog?.dismiss()
        val dialog = Dialog(host, R.style.Theme_App_Dialog)
        licensesDialog = dialog
        dialog.setContentView(R.layout.dialog_list_choice)
        dialog.findViewById<TextView>(R.id.dialog_title).text = getString(R.string.app_about_legal_hint)
        val recycler = dialog.findViewById<RecyclerView>(R.id.dialog_recycler_view)
        recycler.layoutManager = LinearLayoutManager(host)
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
            host.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            // На ТВ браузера часто нет: ссылка и так видна в описании пункта
            Toast.makeText(host, getString(R.string.link_no_browser, url), Toast.LENGTH_LONG).show()
        }
    }

    /** Сброс всех настроек. Фокус в подтверждении стоит на "Отмена" (первый пункт). */
    private fun showResetSettingsDialog() {
        val options = listOf(getString(R.string.cancel), getString(R.string.reset_settings_confirm))
        showSingleChoiceDialog(getString(R.string.reset_settings_title), options, -1) { index ->
            if (index != 1) return@showSingleChoiceDialog
            val repository = SettingsRepository.getInstance(host)
            val customLanguage = repository.getAppLanguage() != SettingsRepository.LANG_SYSTEM_DEFAULT
            repository.resetAllSettings()
            Toast.makeText(host, R.string.reset_settings_done, Toast.LENGTH_SHORT).show()
            // Открываем экран заново: пункты и ViewModel читают уже сброшенные значения
            onReset()
            if (customLanguage) applyAppLocale(SettingsRepository.LANG_SYSTEM_DEFAULT)
        }
    }

    private fun availableOsdButtons(): List<String> = SettingsRepository.HIDEABLE_BUTTONS.filter {
        it != SettingsRepository.BUTTON_PIP || (!host.isLunaTv() &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            host.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE))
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
        choiceDialog = ChoiceDialog.show(host, title, items, currentIndex, onSelected)
    }

    private fun applyAppLocale(selectedCode: String) {
        val appLocale = if (selectedCode == SettingsRepository.LANG_SYSTEM_DEFAULT) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(selectedCode)
        }
        onLocaleChanging()
        AppCompatDelegate.setApplicationLocales(appLocale)
        // UI обновится автоматически после пересоздания Activity
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        if (!updateViewModel.isUpdateChannelConfigured) return
        updateDialog?.dismiss()

        updateDialog = Dialog(host, R.style.Theme_App_Dialog)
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
        audioMixDialog.show(host, settingsViewModel)
    }

    private fun showLanguageSelectionDialog(
        title: String,
        languageCodes: List<String>,
        currentCode: String,
        onLanguageSelected: (String) -> Unit
    ) {
        val languageItems = languageCodes.map { langCode ->
            langCode to LocaleUtils.getFormattedLanguageName(langCode, host)
        }

        val languageNames = languageItems.map { it.second }
        val currentIndex = languageItems.indexOfFirst { it.first == currentCode }.coerceAtLeast(0)

        showSingleChoiceDialog(title, languageNames, currentIndex) { which ->
            onLanguageSelected(languageItems[which].first)
        }
    }

    private fun updateLangUI(textView: TextView, langCode: String) {
        textView.text = LocaleUtils.getFormattedLanguageName(langCode, host)
    }

    fun release() {
        if (::navigation.isInitialized) navigation.release()
        pageInflater.release()
        dismissDialogs()
    }

    private fun dismissDialogs() {
        audioMixDialog.dismiss()
        choiceDialog?.dismiss()
        licensesDialog?.dismiss()
        updateDialog?.dismiss()
        choiceDialog = null
        licensesDialog = null
        updateDialog = null
    }
}
