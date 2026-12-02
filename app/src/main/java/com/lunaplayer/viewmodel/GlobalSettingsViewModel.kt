package com.lunaplayer.viewmodel

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.media3.exoplayer.DefaultRenderersFactory
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.AudioMixerLogic
import com.lunaplayer.model.AudioTrackStat

/**
 * ViewModel для управления всеми глобальными настройками приложения.
 * Инкапсулирует логику чтения/записи из SettingsRepository и предоставляет LiveData для UI.
 */
class GlobalSettingsViewModel(application: Application) : AndroidViewModel(application) {
    val repository = SettingsRepository.getInstance(application)

    private val initializedReaders = mutableListOf<() -> Unit>()

    // Keep lazy initialization and observer identity, but allow a retained screen to
    // refresh only values it has actually used after playback or another screen changed them.
    private fun <T> refreshable(read: () -> T): Lazy<MutableLiveData<T>> = lazy {
        val data = MutableLiveData(read())
        initializedReaders.add {
            val current = read()
            if (data.value != current) data.value = current
        }
        data
    }

    internal fun refreshInitializedValues(): Int {
        val readers = initializedReaders.toList()
        readers.forEach { it() }
        return readers.size
    }

    // Initialize values only when the corresponding page or dialog uses them.
    // In particular, opening Playback must not parse audio-track history or initialize video/network settings.
    // Keep the same LiveData instance for all subsequent observations and writes.
    // --- Playback Settings ---
    private val _isAutoPipEnabled by refreshable { repository.isAutoPipEnabled() }
    val isAutoPipEnabled: LiveData<Boolean> get() = _isAutoPipEnabled

    private val _videoDecoderPriority by refreshable { repository.getVideoDecoderPriority() }
    val videoDecoderPriority: LiveData<Int> get() = _videoDecoderPriority
    private val _av1ThroughputEnabled by refreshable { repository.isAv1ThroughputEnabled() }
    val av1ThroughputEnabled: LiveData<Boolean> get() = _av1ThroughputEnabled
    private val _audioDecoderPriority by refreshable { repository.getAudioDecoderPriority() }
    val audioDecoderPriority: LiveData<Int> get() = _audioDecoderPriority

    private val _isTunnelingEnabled by refreshable { repository.isTunnelingEnabled() }
    val isTunnelingEnabled: LiveData<Boolean> get() = _isTunnelingEnabled

    private val _isHdr10PlusEnabled by refreshable { repository.isHdr10PlusEnabled() }
    val isHdr10PlusEnabled: LiveData<Boolean> get() = _isHdr10PlusEnabled
    private val _isHdAudioIecEnabled by refreshable { repository.isHdAudioIecEnabled() }
    val isHdAudioIecEnabled: LiveData<Boolean> get() = _isHdAudioIecEnabled

    private val _dvMode by refreshable { repository.getDvMode() }
    val dvMode: LiveData<Int> get() = _dvMode

    private val _isFrameRateMatchingEnabled by refreshable { repository.isFrameRateMatchingEnabled() }
    val isFrameRateMatchingEnabled: LiveData<Boolean> get() = _isFrameRateMatchingEnabled

    private val _isAfrResolutionSwitchEnabled by refreshable { repository.isAfrResolutionSwitchEnabled() }
    val isAfrResolutionSwitchEnabled: LiveData<Boolean> get() = _isAfrResolutionSwitchEnabled

    private val _isAfrFpsCorrectionEnabled by refreshable { repository.isAfrFpsCorrectionEnabled() }
    val isAfrFpsCorrectionEnabled: LiveData<Boolean> get() = _isAfrFpsCorrectionEnabled

    private val _isAfrDoubleRefreshRateEnabled by refreshable { repository.isAfrDoubleRefreshRateEnabled() }
    val isAfrDoubleRefreshRateEnabled: LiveData<Boolean> get() = _isAfrDoubleRefreshRateEnabled

    private val _isAfrSkip24RateEnabled by refreshable { repository.isAfrSkip24RateEnabled() }
    val isAfrSkip24RateEnabled: LiveData<Boolean> get() = _isAfrSkip24RateEnabled

    private val _afrPauseMs by refreshable { repository.getAfrPauseMs() }
    val afrPauseMs: LiveData<Int> get() = _afrPauseMs

    private val _isAfrSkipShortsEnabled by refreshable { repository.isAfrSkipShortsEnabled() }
    val isAfrSkipShortsEnabled: LiveData<Boolean> get() = _isAfrSkipShortsEnabled

    private val _isSkipSilenceEnabled by refreshable { repository.isSkipSilenceEnabled() }
    val isSkipSilenceEnabled: LiveData<Boolean> get() = _isSkipSilenceEnabled

    private val _loudnessBoost by refreshable { repository.getLoudnessBoost() }
    val loudnessBoost: LiveData<Int> get() = _loudnessBoost

    // --- Audio Mix Settings ---
    private val _isStereoDownmixEnabled by refreshable { repository.isStereoDownmixEnabled() }
    val isStereoDownmixEnabled: LiveData<Boolean> get() = _isStereoDownmixEnabled

    private val _mixPresetId by refreshable { repository.getMixPreset() }
    val mixPresetId: LiveData<Int> get() = _mixPresetId

    // Custom Mix Params (для диалога)
    private val _mixParams by refreshable { AudioMixerLogic.getParamsForPreset(AudioMixerLogic.MixPreset.CUSTOM, repository) }
    val mixParams: LiveData<AudioMixerLogic.MixParams> get() = _mixParams

    // --- Language Settings ---
    private val _preferredAudioLang by refreshable { repository.getPreferredAudioLang() }
    val preferredAudioLang: LiveData<String> get() = _preferredAudioLang

    private val _preferredSubLang by refreshable { repository.getPreferredSubLang() }
    val preferredSubLang: LiveData<String> get() = _preferredSubLang

    private val _appLanguage by refreshable { repository.getAppLanguage() }
    val appLanguage: LiveData<String> get() = _appLanguage

    // --- UI Settings ---
    private val _pauseDimLevel by refreshable { repository.getPauseDimLevel() }
    val pauseDimLevel: LiveData<Int> get() = _pauseDimLevel

    private val _isRememberZoomEnabled by refreshable { repository.isRememberZoomEnabled() }
    val isRememberZoomEnabled: LiveData<Boolean> get() = _isRememberZoomEnabled

    private val _isShowPlaylistIndexEnabled by refreshable { repository.isShowPlaylistIndexEnabled() }
    val isShowPlaylistIndexEnabled: LiveData<Boolean> get() = _isShowPlaylistIndexEnabled

    private val _isConfirmExitEnabled by refreshable { repository.isConfirmExitEnabled() }
    val isConfirmExitEnabled: LiveData<Boolean> get() = _isConfirmExitEnabled

    private val _clockTransparency by refreshable { repository.getClockTransparency() }
    val clockTransparency: LiveData<Int> get() = _clockTransparency

    private val _onlineSegmentSearch by refreshable { repository.isOnlineSegmentSearchEnabled() }
    val onlineSegmentSearch: LiveData<Boolean> get() = _onlineSegmentSearch

    fun setOnlineSegmentSearch(enabled: Boolean) {
        repository.setOnlineSegmentSearchEnabled(enabled)
        _onlineSegmentSearch.value = enabled
    }

    private val _segmentSkipMode by refreshable { repository.getSegmentSkipMode() }
    val segmentSkipMode: LiveData<Int> get() = _segmentSkipMode

    fun setSegmentSkipMode(mode: Int) {
        repository.setSegmentSkipMode(mode)
        _segmentSkipMode.value = repository.getSegmentSkipMode()
    }

    private val _autoAdvance by refreshable { repository.isAutoAdvanceEnabled() }
    val autoAdvance: LiveData<Boolean> get() = _autoAdvance
    fun setAutoAdvance(enabled: Boolean) {
        repository.setAutoAdvanceEnabled(enabled)
        _autoAdvance.value = enabled
    }

    private val _episodePreload by refreshable { repository.isEpisodePreloadEnabled() }
    val episodePreload: LiveData<Boolean> get() = _episodePreload
    fun setEpisodePreload(enabled: Boolean) {
        repository.setEpisodePreloadEnabled(enabled)
        _episodePreload.value = enabled
    }

    private val _resumeModeAction by refreshable { repository.getResumeMode() }
    val resumeModeAction: LiveData<Int> get() = _resumeModeAction

    private val _externalPositionMode by refreshable { repository.getExternalPositionMode() }
    val externalPositionMode: LiveData<Int> get() = _externalPositionMode

    private val _upButtonAction by refreshable { repository.getUpButtonAction() }
    val upButtonAction: LiveData<Int> get() = _upButtonAction

    private val _okButtonAction by refreshable { repository.getOkButtonAction() }
    val okButtonAction: LiveData<Int> get() = _okButtonAction

    private val _downButtonAction by refreshable { repository.getDownButtonAction() }
    val downButtonAction: LiveData<Int> get() = _downButtonAction
    fun setDownButtonAction(action: Int) {
        repository.setDownButtonAction(action)
        _downButtonAction.value = repository.getDownButtonAction()
    }
    private val _seekBackSeconds by refreshable { repository.getSeekBackSeconds() }
    val seekBackSeconds: LiveData<Int> get() = _seekBackSeconds
    fun setSeekBackSeconds(seconds: Int) {
        repository.setSeekBackSeconds(seconds)
        _seekBackSeconds.value = repository.getSeekBackSeconds()
    }
    private val _seekForwardSeconds by refreshable { repository.getSeekForwardSeconds() }
    val seekForwardSeconds: LiveData<Int> get() = _seekForwardSeconds
    fun setSeekForwardSeconds(seconds: Int) {
        repository.setSeekForwardSeconds(seconds)
        _seekForwardSeconds.value = repository.getSeekForwardSeconds()
    }
    private val _adaptiveSeekEnabled by refreshable { repository.isAdaptiveSeekEnabled() }
    val adaptiveSeekEnabled: LiveData<Boolean> get() = _adaptiveSeekEnabled
    fun setAdaptiveSeekEnabled(enabled: Boolean) {
        repository.setAdaptiveSeekEnabled(enabled)
        _adaptiveSeekEnabled.value = enabled
    }
    private val _seekAccelerationEnabled by refreshable { repository.isSeekAccelerationEnabled() }
    val seekAccelerationEnabled: LiveData<Boolean> get() = _seekAccelerationEnabled
    fun setSeekAccelerationEnabled(enabled: Boolean) {
        repository.setSeekAccelerationEnabled(enabled)
        _seekAccelerationEnabled.value = enabled
    }
    private val _seekOnFirstArrowEnabled by refreshable { repository.isSeekOnFirstArrowEnabled() }
    val seekOnFirstArrowEnabled: LiveData<Boolean> get() = _seekOnFirstArrowEnabled
    fun setSeekOnFirstArrowEnabled(enabled: Boolean) {
        repository.setSeekOnFirstArrowEnabled(enabled)
        _seekOnFirstArrowEnabled.value = enabled
    }

    private val _defaultPlaybackSpeed by refreshable { repository.getDefaultPlaybackSpeed() }
    val defaultPlaybackSpeed: LiveData<Float> get() = _defaultPlaybackSpeed

    private val _horizontalSwipeAction by refreshable { repository.getHorizontalSwipeAction() }
    val horizontalSwipeAction: LiveData<Int> get() = _horizontalSwipeAction

    private val _isBackButtonEnabled by refreshable { repository.isBackButtonEnabled() }
    val isBackButtonEnabled: LiveData<Boolean> get() = _isBackButtonEnabled

    private val _hiddenControlButtons by refreshable { repository.getHiddenControlButtons() }
    val hiddenControlButtons: LiveData<Set<String>> get() = _hiddenControlButtons

    // --- Playlist Settings ---
    private val _isLiveModeEnabled by refreshable { repository.isLiveModeEnabled() }
    val isLiveModeEnabled: LiveData<Boolean> get() = _isLiveModeEnabled

    private val _isShowInfoOnTrackChange by refreshable { repository.isShowInfoOnTrackChange() }
    val isShowInfoOnTrackChange: LiveData<Boolean> get() = _isShowInfoOnTrackChange

    fun toggleLiveMode(enabled: Boolean) {
        repository.setLiveModeEnabled(enabled)
        _isLiveModeEnabled.value = enabled
    }

    private val _subtitleAutoMode by refreshable { repository.getSubtitleAutoMode() }
    val subtitleAutoMode: LiveData<Int> get() = _subtitleAutoMode

    private val _subtitleMemoryEnabled by refreshable { repository.isSubtitleMemoryEnabled() }
    val subtitleMemoryEnabled: LiveData<Boolean> get() = _subtitleMemoryEnabled
    fun setSubtitleMemoryEnabled(enabled: Boolean) {
        repository.setSubtitleMemoryEnabled(enabled)
        _subtitleMemoryEnabled.value = enabled
    }

    private val _strictSubtitleLanguageEnabled by refreshable { repository.isStrictSubtitleLanguageEnabled() }
    val strictSubtitleLanguageEnabled: LiveData<Boolean> get() = _strictSubtitleLanguageEnabled
    fun setStrictSubtitleLanguageEnabled(enabled: Boolean) {
        repository.setStrictSubtitleLanguageEnabled(enabled)
        _strictSubtitleLanguageEnabled.value = enabled
    }

    fun setSubtitleAutoMode(mode: Int) {
        repository.setSubtitleAutoMode(mode)
        _subtitleAutoMode.value = mode
    }

    private val _audioTrackMemoryMode by refreshable { repository.getAudioTrackMemoryMode() }
    val audioTrackMemoryMode: LiveData<Int> get() = _audioTrackMemoryMode
    private val _justPlusDubMemoryEnabled by refreshable { repository.isJustPlusDubMemoryEnabled() }
    val justPlusDubMemoryEnabled: LiveData<Boolean> get() = _justPlusDubMemoryEnabled
    fun setJustPlusDubMemoryEnabled(enabled: Boolean) {
        repository.setJustPlusDubMemoryEnabled(enabled)
        _justPlusDubMemoryEnabled.value = enabled
    }

    fun clearAudioMemory() {
        repository.clearAudioMemory()
        _audioTrackStats.value = repository.getAudioTrackStats()
    }

    private val _soundLevelingEnabled by refreshable { repository.isDynamicRangeCompressionEnabled() }
    val soundLevelingEnabled: LiveData<Boolean> get() = _soundLevelingEnabled
    fun setSoundLevelingEnabled(enabled: Boolean) {
        repository.setDynamicRangeCompressionEnabled(enabled)
        _soundLevelingEnabled.value = enabled
    }

    fun setAudioTrackMemoryMode(mode: Int) {
        repository.setAudioTrackMemoryMode(mode)
        _audioTrackMemoryMode.value = mode
    }

    // Список приоритетов аудиодорожек (наиболее используемые)
    private val _audioTrackStats by refreshable { repository.getAudioTrackStats() }
    val audioTrackStats: LiveData<List<AudioTrackStat>> get() = _audioTrackStats

    fun moveAudioTrackStat(from: Int, to: Int) {
        repository.moveAudioTrackStat(from, to)
        _audioTrackStats.value = repository.getAudioTrackStats()
    }

    fun removeAudioTrackStat(index: Int) {
        repository.removeAudioTrackStat(index)
        _audioTrackStats.value = repository.getAudioTrackStats()
    }

    fun toggleShowInfoOnTrackChange(enabled: Boolean) {
        repository.setShowInfoOnTrackChange(enabled)
        _isShowInfoOnTrackChange.value = enabled
    }

    // --- Buffer Settings ---
    private val _bufferDisplayMode by refreshable { repository.getBufferDisplayMode() }
    val bufferDisplayMode: LiveData<Int> get() = _bufferDisplayMode
    private val _targetBufferMB by refreshable { repository.getTargetBufferCorrectMB() }
    val targetBufferMB: LiveData<Int> get() = _targetBufferMB
    val targetBufferOptions by lazy { repository.getTargetBufferOptions() }

    // --- Actions ---
    fun toggleAutoPip(enabled: Boolean) {
        repository.setAutoPipEnabled(enabled)
        _isAutoPipEnabled.value = enabled
    }

    fun setBufferDisplayMode(mode: Int) {
        repository.setBufferDisplayMode(mode)
        _bufferDisplayMode.value = mode
    }

    fun setTargetBufferMB(sizeInMB: Int) {
        repository.setTargetBufferMB(sizeInMB)
        _targetBufferMB.value = sizeInMB
    }

    fun toggleRememberZoom(enabled: Boolean) {
        repository.setRememberZoomEnabled(enabled)
        _isRememberZoomEnabled.value = enabled
    }

    fun toggleConfirmExit(enabled: Boolean) {
        repository.setConfirmExitEnabled(enabled)
        _isConfirmExitEnabled.value = enabled
    }

    fun toggleShowPlaylistIndex(enabled: Boolean) {
        repository.setShowPlaylistIndexEnabled(enabled)
        _isShowPlaylistIndexEnabled.value = enabled
    }

    fun setClockTransparency(transparency: Int) {
        repository.setClockTransparency(transparency)
        _clockTransparency.value = transparency
    }

    private val _osdTimeoutSeconds by refreshable { repository.getOsdTimeoutSeconds() }
    val osdTimeoutSeconds: LiveData<Int> get() = _osdTimeoutSeconds
    fun setOsdTimeoutSeconds(seconds: Int) {
        repository.setOsdTimeoutSeconds(seconds)
        _osdTimeoutSeconds.value = repository.getOsdTimeoutSeconds()
    }

    private val _pauseDimDelaySeconds by refreshable { repository.getPauseDimDelaySeconds() }
    val pauseDimDelaySeconds: LiveData<Int> get() = _pauseDimDelaySeconds
    fun setPauseDimDelaySeconds(seconds: Int) {
        repository.setPauseDimDelaySeconds(seconds)
        _pauseDimDelaySeconds.value = repository.getPauseDimDelaySeconds()
    }

    // Перебор режимов по кругу: HW+ -> SW -> HW
    private fun nextDecoderPriority(current: Int?): Int = when (current ?: DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER) {
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
        else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
    }

    fun toggleAv1Throughput(enabled: Boolean) {
        repository.setAv1ThroughputEnabled(enabled)
        _av1ThroughputEnabled.value = enabled
    }

    fun setVideoDecoderPriority(mode: Int) {
        repository.setVideoDecoderPriority(mode)
        _videoDecoderPriority.value = mode
    }

    fun toggleAudioDecoderPriority() = setAudioDecoderPriority(nextDecoderPriority(_audioDecoderPriority.value))

    fun setAudioDecoderPriority(mode: Int) {
        repository.setAudioDecoderPriority(mode)
        _audioDecoderPriority.value = mode
    }

    @StringRes
    fun getAudioDecoderLabelResId(mode: Int): Int = when (mode) {
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF -> R.string.decoder_audio_system
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER -> R.string.decoder_audio_ffmpeg
        else -> R.string.decoder_audio_auto
    }

    fun toggleHdr10Plus(enabled: Boolean) {
        repository.setHdr10PlusEnabled(enabled)
        _isHdr10PlusEnabled.value = enabled
    }

    fun toggleTunneling(enabled: Boolean) {
        repository.setTunnelingEnabled(enabled)
        _isTunnelingEnabled.value = enabled
    }

    fun toggleHdAudioIec(enabled: Boolean) {
        repository.setHdAudioIecEnabled(enabled)
        _isHdAudioIecEnabled.value = enabled
    }

    fun setDvMode(mode: Int) {
        repository.setDvMode(mode)
        _dvMode.value = mode
    }

    fun toggleFrameRateMatching(enabled: Boolean) {
        repository.setFrameRateMatchingEnabled(enabled)
        _isFrameRateMatchingEnabled.value = enabled
    }

    fun toggleAfrResolutionSwitch(enabled: Boolean) {
        repository.setAfrResolutionSwitchEnabled(enabled)
        _isAfrResolutionSwitchEnabled.value = enabled
    }

    fun toggleAfrFpsCorrection(enabled: Boolean) {
        repository.setAfrFpsCorrectionEnabled(enabled)
        _isAfrFpsCorrectionEnabled.value = enabled
    }

    fun toggleAfrDoubleRefreshRate(enabled: Boolean) {
        repository.setAfrDoubleRefreshRateEnabled(enabled)
        _isAfrDoubleRefreshRateEnabled.value = enabled
    }

    fun toggleAfrSkip24Rate(enabled: Boolean) {
        repository.setAfrSkip24RateEnabled(enabled)
        _isAfrSkip24RateEnabled.value = enabled
    }

    fun setAfrPause(ms: Int) {
        repository.setAfrPauseMs(ms)
        _afrPauseMs.value = ms
    }

    fun toggleAfrSkipShorts(enabled: Boolean) {
        repository.setAfrSkipShortsEnabled(enabled)
        _isAfrSkipShortsEnabled.value = enabled
    }

    fun toggleSkipSilence(enabled: Boolean) {
        repository.setSkipSilenceEnabled(enabled)
        _isSkipSilenceEnabled.value = enabled
    }

    fun setPauseDimLevel(level: Int) {
        repository.setPauseDimLevel(level)
        _pauseDimLevel.value = level
    }

    fun cycleLoudnessBoost() {
        val current = _loudnessBoost.value ?: 0
        val next = if (current >= 1000) 0 else current + 200
        setLoudnessBoost(next)
    }

    fun setLoudnessBoost(boost: Int) {
        val value = boost.coerceIn(0, 1000)
        repository.setLoudnessBoost(value)
        _loudnessBoost.value = value
    }

    fun setPreferredAudioLang(langCode: String) {
        repository.setPreferredAudioLang(langCode)
        _preferredAudioLang.value = langCode
    }

    fun setPreferredSubLang(langCode: String) {
        repository.setPreferredSubLang(langCode)
        _preferredSubLang.value = langCode
    }

    fun setAppLanguage(langCode: String) {
        repository.setAppLanguage(langCode)
        _appLanguage.value = langCode
    }

    fun setExternalPositionMode(mode: Int) {
        repository.setExternalPositionMode(mode)
        _externalPositionMode.value = mode
    }

    fun setResumeModeAction(action: Int) {
        repository.setResumeMode(action)
        _resumeModeAction.value = action
    }

    fun setUpButtonAction(action: Int) {
        repository.setUpButtonAction(action)
        _upButtonAction.value = action
    }

    fun setOkButtonAction(action: Int) {
        repository.setOkButtonAction(action)
        _okButtonAction.value = action
    }

    private val _isVolumeBrightnessGestures by refreshable { repository.isVolumeBrightnessGesturesEnabled() }
    val isVolumeBrightnessGestures: LiveData<Boolean> get() = _isVolumeBrightnessGestures

    fun toggleVolumeBrightnessGestures(enabled: Boolean) {
        repository.setVolumeBrightnessGesturesEnabled(enabled)
        _isVolumeBrightnessGestures.value = enabled
    }

    fun setDefaultPlaybackSpeed(speed: Float) {
        repository.setDefaultPlaybackSpeed(speed)
        _defaultPlaybackSpeed.value = speed
    }

    fun getCustomPlaybackSpeed(): Float = repository.getCustomPlaybackSpeed()

    fun setHorizontalSwipeAction(action: Int) {
        repository.setHorizontalSwipeAction(action)
        _horizontalSwipeAction.value = action
    }

    fun toggleBackButton(enabled: Boolean) {
        repository.setBackButtonEnabled(enabled)
        _isBackButtonEnabled.value = enabled
    }

    fun setHiddenControlButtons(buttons: Set<String>) {
        repository.setHiddenControlButtons(buttons)
        _hiddenControlButtons.value = buttons
    }

    // --- Downmix Logic ---

    fun toggleStereoDownmix(enabled: Boolean) {
        repository.setStereoDownmixEnabled(enabled)
        _isStereoDownmixEnabled.value = enabled
    }

    fun setMixPreset(presetId: Int) {
        repository.setMixPreset(presetId)
        _mixPresetId.value = presetId
        // Если переключились на пресет, обновляем кастомные параметры, чтобы они отражали текущие значения
        if (presetId != AudioMixerLogic.MixPreset.CUSTOM.id) {
            val params = AudioMixerLogic.getParamsForPreset(AudioMixerLogic.MixPreset.entries.find { it.id == presetId } ?: AudioMixerLogic.MixPreset.STANDARD, repository)
            _mixParams.value = params
        }
    }

    /**
     * Обновляет кастомный параметр микширования.
     * Вызывается только если выбран CUSTOM пресет.
     */
    fun updateCustomMixParam(type: String, value: Float) {
        if (_mixPresetId.value != AudioMixerLogic.MixPreset.CUSTOM.id) return

        when (type) {
            "front" -> repository.setMixFront(value)
            "center" -> repository.setMixCenter(value)
            "rear" -> repository.setMixRear(value)
            "middle" -> repository.setMixMiddle(value)
            "lfe" -> repository.setMixLfe(value)
        }
        // LiveData не обновляем тут, чтобы разорвать циклическую связь
        // это решении баги по застреванию ползунков на значениях  кратных 52 из-за приведения типов
    }

    fun resetCustomMixParams() {
        repository.setMixFront(1.0f)
        repository.setMixCenter(1.0f)
        repository.setMixRear(1.0f)
        repository.setMixMiddle(1.0f)
        repository.setMixLfe(0.0f)
        _mixParams.value = AudioMixerLogic.getParamsForPreset(AudioMixerLogic.MixPreset.CUSTOM, repository)
    }

    fun refreshCustomMixParams() {
        _mixParams.value = AudioMixerLogic.getParamsForPreset(AudioMixerLogic.MixPreset.CUSTOM, repository)
    }

    // --- UI Helpers ---

    private val _defaultResizeMode by refreshable { repository.getDefaultResizeMode() }
    val defaultResizeMode: LiveData<com.lunaplayer.model.ResizeMode> get() = _defaultResizeMode
    fun setDefaultResizeMode(mode: com.lunaplayer.model.ResizeMode) {
        repository.setDefaultResizeMode(mode)
        _defaultResizeMode.value = mode
    }

    private val _defaultAspectRatio by refreshable { repository.getDefaultAspectRatioMode() }
    val defaultAspectRatio: LiveData<com.lunaplayer.model.AspectRatioMode> get() = _defaultAspectRatio
    fun setDefaultAspectRatio(mode: com.lunaplayer.model.AspectRatioMode) {
        repository.setDefaultAspectRatioMode(mode)
        _defaultAspectRatio.value = mode
    }

    private val _defaultZoomScale by refreshable { repository.getZoomScalePercent() }
    val defaultZoomScale: LiveData<Int> get() = _defaultZoomScale
    fun setDefaultZoomScale(percent: Int) {
        repository.setZoomScalePercent(percent)
        _defaultZoomScale.value = repository.getZoomScalePercent()
    }

    private val _videoStatisticsEnabled by refreshable { repository.isVideoStatisticsEnabled() }
    val videoStatisticsEnabled: LiveData<Boolean> get() = _videoStatisticsEnabled
    fun setVideoStatisticsEnabled(enabled: Boolean) {
        repository.setVideoStatisticsEnabled(enabled)
        _videoStatisticsEnabled.value = enabled
    }

    @StringRes
    fun getAv1DecoderLabelResId(mode: Int): Int = when (mode) {
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF -> R.string.av1_decoder_system
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER -> R.string.av1_decoder_prefer_software
        else -> R.string.av1_decoder_auto
    }

    fun getDecoderValueString(mode: Int): String {
        return when (mode) {
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF -> "HW"
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON -> "HW+"
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER -> "SW"
            else -> "Unknown"
        }
    }

    @StringRes
    fun getDecoderDescResId(mode: Int, video: Boolean): Int {
        return when (mode) {
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF -> R.string.decoder_only_device
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER ->
                if (video) R.string.decoder_video_prefer_app else R.string.decoder_audio_prefer_app
            else -> if (video) R.string.decoder_video_prefer_device else R.string.decoder_audio_prefer_device
        }
    }

    @StringRes
    fun getAfrDescResId(enabled: Boolean): Int =
        if (enabled) R.string.pref_framerate_matching_on else R.string.pref_framerate_matching_off

    @StringRes
    fun getSkipSilenceDescResId(enabled: Boolean): Int =
        if (enabled) R.string.pref_skip_silence_on else R.string.pref_skip_silence_off

}