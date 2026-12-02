package com.lunaplayer.data

import android.content.Context
import androidx.core.content.edit
import androidx.media3.exoplayer.DefaultRenderersFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import com.lunaplayer.model.HistoryEntry
import com.lunaplayer.model.SavedPlaylist
import com.lunaplayer.model.SmbServer
import com.lunaplayer.model.SubtitleStyle

@RunWith(RobolectricTestRunner::class)
class SettingsRepositoryTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("global_prefs", Context.MODE_PRIVATE)

    @Before
    fun resetSingletons() {
        // Синглтоны живут между тестами, а приложение Robolectric для каждого теста новое
        listOf(SettingsRepository::class.java, AppDatabase::class.java).forEach { cls ->
            cls.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
    }

    private fun repo() = SettingsRepository.getInstance(context)

    private fun SettingsRepository.order() = getAudioTrackStats().map { it.signature }

    @Test
    fun `audio tracks are ordered by count, recent first on equal count`() {
        val repo = repo()
        repo.recordAudioTrackChoice("A", "Track A")
        repo.recordAudioTrackChoice("B", "Track B")
        repo.recordAudioTrackChoice("B", "Track B")
        repo.recordAudioTrackChoice("C", "Track C")

        assertEquals(listOf("B", "C", "A"), repo.order())
        assertEquals(listOf(2, 1, 1), repo.getAudioTrackStats().map { it.count })
    }

    @Test
    fun `moved tracks keep their place regardless of counts`() {
        val repo = repo()
        repo.recordAudioTrackChoice("A", "A")
        repo.recordAudioTrackChoice("B", "B")
        repo.recordAudioTrackChoice("B", "B")
        repo.recordAudioTrackChoice("C", "C") // B, C, A

        repo.moveAudioTrackStat(1, 0) // C, B закреплены
        assertEquals(listOf("C", "B", "A"), repo.order())

        repeat(5) { repo.recordAudioTrackChoice("A", "A") }
        repo.recordAudioTrackChoice("D", "D")
        // Незакрепленные - после закрепленных, по счетчику
        assertEquals(listOf("C", "B", "A", "D"), repo.order())
        assertEquals(listOf(true, true, false, false), repo.getAudioTrackStats().map { it.pinned })
    }

    @Test
    fun `move down and remove`() {
        val repo = repo()
        listOf("A", "B", "C").forEach { repo.recordAudioTrackChoice(it, it) } // C, B, A

        repo.moveAudioTrackStat(0, 1)
        assertEquals(listOf("B", "C", "A"), repo.order())

        repo.removeAudioTrackStat(0)
        assertEquals(listOf("C", "A"), repo.order())
    }

    @Test
    fun `list keeps the most recent tracks when full`() {
        val repo = repo()
        repeat(25) { repo.recordAudioTrackChoice("t$it", "t$it") }

        val order = repo.order()
        assertEquals(SettingsRepository.MAX_AUDIO_TRACK_STATS, order.size)
        assertEquals("t24", order.first())
        assertFalse("t0" in order)
    }

    @Test
    fun `dolby vision switch is migrated to the mode`() {
        prefs.edit { putBoolean("map_dv_to_hevc", false) }
        assertEquals(SettingsRepository.DV_MODE_OFF, repo().getDvMode())
        assertFalse(prefs.contains("map_dv_to_hevc"))
    }

    @Test
    fun `dolby vision is auto by default`() {
        assertEquals(SettingsRepository.DV_MODE_AUTO, repo().getDvMode())
        assertTrue(prefs.contains("dv_mode"))
    }

    @Test
    fun `hdr10 mode stored by default is moved to auto once`() {
        // Версия 1.4.0 записывала "HDR10/HLG" (DV_MODE_ALWAYS) как значение по умолчанию
        prefs.edit { putInt("dv_mode", SettingsRepository.DV_MODE_ALWAYS) }
        val repo = repo()
        assertEquals(SettingsRepository.DV_MODE_AUTO, repo.getDvMode())
        // Выбранный после этого "HDR10/HLG" сохраняется
        repo.setDvMode(SettingsRepository.DV_MODE_ALWAYS)
        assertEquals(SettingsRepository.DV_MODE_ALWAYS, repo.getDvMode())
    }

    @Test
    fun `explicit dolby vision mode is kept`() {
        prefs.edit { putInt("dv_mode", SettingsRepository.DV_MODE_OFF) }
        assertEquals(SettingsRepository.DV_MODE_OFF, repo().getDvMode())
    }

    @Test
    fun `video and audio decoder priorities start from the old common setting`() {
        prefs.edit { putInt("decoder_priority", DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF) }
        val repo = repo()
        assertEquals(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF, repo.getVideoDecoderPriority())
        assertEquals(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF, repo.getAudioDecoderPriority())
        // Настройки независимы
        repo.setAudioDecoderPriority(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        assertEquals(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF, repo.getVideoDecoderPriority())
        assertEquals(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER, repo.getAudioDecoderPriority())
    }

    @Test
    fun `av1 prefers device decoders and ffmpeg prefers the app by default`() {
        assertEquals(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON, repo().getVideoDecoderPriority())
        assertEquals(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER, repo().getAudioDecoderPriority())
    }

    @Test
    fun `clock switch is migrated to transparency`() {
        prefs.edit { putBoolean("show_clock", true) }
        assertEquals(0, repo().getClockTransparency())
        assertFalse(prefs.contains("show_clock"))
    }

    @Test
    fun `subtitle style is stored and defaults to the standard look`() {
        val repo = repo()
        assertEquals(SubtitleStyle(), repo.getSubtitleStyle())

        val custom = SubtitleStyle(
            font = 2, sizePercent = 130, textColor = 0xFFFFEB3B.toInt(), backgroundColor = 0,
            edgeType = 1, edgeColor = 0xFF424242.toInt(), bottomPercent = 15, applyEmbedded = false
        )
        repo.setSubtitleStyle(custom)
        assertEquals(custom, repo.getSubtitleStyle())
    }

    @Test
    fun `obsolete stereo preferences are removed without touching audio settings`() {
        prefs.edit {
            putInt("def_anaglyph_type", 3)
            putFloat("vr_k1", 0.5f)
            putBoolean("calib_red_cyan_set", true)
            putBoolean("stereo_downmix", false)
        }
        val repo = repo()
        assertFalse(prefs.contains("def_anaglyph_type"))
        assertFalse(prefs.contains("vr_k1"))
        assertFalse(prefs.contains("calib_red_cyan_set"))
        assertFalse(repo.isStereoDownmixEnabled())
    }

    @Test
    fun `defaults keep the previous behaviour`() {
        val repo = repo()
        assertEquals(SettingsRepository.CLOCK_OFF, repo.getClockTransparency())
        // Кнопка "Вверх": первое нажатие — панель управления, второе — боковое меню
        assertEquals(SettingsRepository.UP_ACTION_CONTROLS, repo.getUpButtonAction())
        assertEquals(SettingsRepository.AUDIO_MEMORY_OFF, repo.getAudioTrackMemoryMode())
        assertEquals(SettingsRepository.EXTERNAL_POSITION_APPLY, repo.getExternalPositionMode())
        assertEquals(SettingsRepository.BUFFER_SIZE_AUTO, repo.getTargetBufferMB())
        assertFalse(repo.isLiveModeEnabled())
        assertFalse(repo.isAutoPipEnabled())
        assertTrue(repo.isConfirmExitEnabled())
        assertTrue(repo.isVolumeBrightnessGesturesEnabled())
    }

    @Test
    fun `old startup playlist becomes a saved playlist once`() {
        prefs.edit { putString("startup_playlist_uri", "http://iptv.example.com/get.php?u=1") }
        val repo = repo()
        val playlists = repo.getSavedPlaylists()
        assertEquals(1, playlists.size)
        assertEquals("iptv.example.com", playlists[0].name)
        assertEquals("http://iptv.example.com/get.php?u=1", playlists[0].url)
        assertFalse(prefs.contains("startup_playlist_uri"))
        // Повторное чтение не добавляет копию
        assertEquals(1, repo.getSavedPlaylists().size)
    }

    @Test
    fun `saved playlists can be added, edited and removed`() {
        val repo = repo()
        repo.putSavedPlaylist(SavedPlaylist("1", "TV", "http://a/tv.m3u"))
        repo.putSavedPlaylist(SavedPlaylist("2", "Films", "http://b/f.m3u"))
        repo.putSavedPlaylist(SavedPlaylist("1", "TV HD", "http://a/hd.m3u"))
        assertEquals(listOf("TV HD", "Films"), repo.getSavedPlaylists().map { it.name })
        repo.removeSavedPlaylist("1")
        assertEquals(listOf("2"), repo.getSavedPlaylists().map { it.id })
    }

    @Test
    fun `watch history keeps one entry per source`() {
        val repo = repo()
        fun entry(source: String, uri: String) = HistoryEntry(HistoryEntry.KIND_FOLDER, source, "S", uri, uri, 5, 10, 0)
        repo.recordWatchHistory(entry("/series", "/series/e1.mkv"))
        repo.recordWatchHistory(entry("/movies", "/movies/m.mkv"))
        repo.recordWatchHistory(entry("/series", "/series/e2.mkv"))
        assertEquals(listOf("/series/e2.mkv", "/movies/m.mkv"), repo.getWatchHistory().map { it.uri })
        repo.removeWatchHistory("folder:/movies")
        assertEquals(1, repo.getWatchHistory().size)
    }

    @Test
    fun `smb servers keep credentials`() {
        val repo = repo()
        repo.putSmbServer(SmbServer("1", "NAS", "smb://nas/Video", "user", "secret", "HOME"))
        repo.putSmbServer(SmbServer("1", "NAS 2", "smb://nas/Video", "user", "secret2", "HOME"))
        val saved = repo.getSmbServers().single()
        assertEquals("NAS 2", saved.name)
        assertEquals("secret2", saved.password)
        assertEquals("HOME", saved.domain)
        repo.removeSmbServer("1")
        assertTrue(repo.getSmbServers().isEmpty())
    }

    @Test
    fun `control bar defaults keep all buttons and no back arrow`() {
        val repo = repo()
        assertTrue(repo.getHiddenControlButtons().isEmpty())
        assertFalse(repo.isBackButtonEnabled())
        assertEquals(SettingsRepository.SWIPE_PLAYLIST, repo.getHorizontalSwipeAction())

        repo.setHiddenControlButtons(setOf(SettingsRepository.BUTTON_SPEED, SettingsRepository.BUTTON_AUDIO))
        assertEquals(setOf(SettingsRepository.BUTTON_SPEED, SettingsRepository.BUTTON_AUDIO), repo.getHiddenControlButtons())
        repo.setHiddenControlButtons(emptySet())
        assertTrue(repo.getHiddenControlButtons().isEmpty())
    }

    @Test
    fun `hdr10plus is enabled by default and restarts the player`() {
        val repo = repo()
        assertTrue(repo.isHdr10PlusEnabled())
        val before = repo.getHardSettingsSignature()
        repo.setHdr10PlusEnabled(false)
        assertFalse(repo.isHdr10PlusEnabled())
        assertTrue(before != repo.getHardSettingsSignature())
    }

    @Test
    fun `reset all settings keeps user data`() {
        val repo = repo()
        repo.putSavedPlaylist(SavedPlaylist("1", "TV", "http://a/tv.m3u"))
        repo.setConfirmExitEnabled(false)
        repo.setAppLanguage("ru")
        repo.setDefaultPlaybackSpeed(1.5f)
        repo.setHiddenControlButtons(setOf(SettingsRepository.BUTTON_SPEED))

        repo.resetAllSettings()

        assertTrue(repo.isConfirmExitEnabled())
        assertEquals(SettingsRepository.LANG_SYSTEM_DEFAULT, repo.getAppLanguage())
        assertEquals(1.0f, repo.getDefaultPlaybackSpeed())
        assertTrue(repo.getHiddenControlButtons().isEmpty())
        assertEquals(listOf("TV"), repo.getSavedPlaylists().map { it.name })
    }

    @Test
    fun `obsolete top panel and resize migrate without losing active settings`() {
        prefs.edit {
            putInt("up_button_action", 1)
            putStringSet("hidden_control_buttons", setOf("resize", "speed", "pip"))
            putBoolean("confirm_exit", false)
        }
        val repo = repo()
        assertEquals(SettingsRepository.UP_ACTION_MENU, repo.getUpButtonAction())
        assertEquals(SettingsRepository.UP_ACTION_MENU, prefs.getInt("up_button_action", -1))
        assertEquals(setOf("speed", "pip"), repo.getHiddenControlButtons())
        assertEquals(setOf("speed", "pip"), prefs.getStringSet("hidden_control_buttons", null))
        assertFalse(repo.isConfirmExitEnabled())
        repo.setUpButtonAction(1)
        assertEquals(SettingsRepository.UP_ACTION_MENU, repo.getUpButtonAction())
        repo.setHiddenControlButtons(setOf("resize", "audio"))
        assertEquals(setOf("audio"), repo.getHiddenControlButtons())
    }

    @Test
    fun `disabled update channel ignores stale cached APK and leaves user data intact`() {
        val repo = repo()
        repo.putSavedPlaylist(SavedPlaylist("1", "TV", "http://a/tv.m3u"))
        repo.saveUpdateInfo("""{"version":"999.0","description":"old","downloadUrl":"https://example.invalid/old.apk","size":1}""")
        val vm = com.lunaplayer.viewmodel.UpdateViewModel(RuntimeEnvironment.getApplication())
        assertFalse(vm.isUpdateChannelConfigured)
        assertNull(vm.updateInfo.value)
        assertNull(repo.getLastUpdateInfo())
        assertEquals(0L, repo.getLastUpdateTime())
        vm.forceCheckUpdates()
        vm.startUpdate()
        assertFalse(vm.isCheckingUpdates.value ?: true)
        assertEquals(listOf("TV"), repo.getSavedPlaylists().map { it.name })
    }

    @Test
    fun `experimental AV1 throughput is opt in and restarts the player`() {
        val repo = repo()
        assertFalse(repo.isAv1ThroughputEnabled())
        val before = repo.getHardSettingsSignature()
        repo.setAv1ThroughputEnabled(true)
        assertTrue(repo.isAv1ThroughputEnabled())
        assertNotEquals(before, repo.getHardSettingsSignature())
        repo.setAv1ThroughputEnabled(false)
        assertEquals(before, repo.getHardSettingsSignature())
    }

    @Test
    fun `playback defaults retain auto advance preload and manual segment skip`() {
        val repo = repo()
        assertTrue(repo.isAutoAdvanceEnabled())
        assertTrue(repo.isEpisodePreloadEnabled())
        assertEquals(SettingsRepository.SEGMENT_SKIP_MANUAL, repo.getSegmentSkipMode())
        val signature = repo.getHardSettingsSignature()
        repo.setAutoAdvanceEnabled(false)
        repo.setEpisodePreloadEnabled(false)
        assertFalse(repo.isAutoAdvanceEnabled())
        assertFalse(repo.isEpisodePreloadEnabled())
        assertEquals(signature, repo.getHardSettingsSignature())
    }

    @Test
    fun `matching legacy skip modes migrate without changing user choice`() {
        prefs.edit {
            putInt("segment_skip_intro", SettingsRepository.SEGMENT_SKIP_AUTO)
            putInt("segment_skip_credits", SettingsRepository.SEGMENT_SKIP_AUTO)
        }
        val repo = repo()
        assertEquals(SettingsRepository.SEGMENT_SKIP_AUTO, repo.getSegmentSkipMode())
        assertFalse(prefs.contains("segment_skip_intro"))
        assertFalse(prefs.contains("segment_skip_credits"))
        repo.setSegmentSkipMode(SettingsRepository.SEGMENT_SKIP_OFF)
        assertEquals(SettingsRepository.SEGMENT_SKIP_OFF, repo.getSegmentSkipMode())
    }

    @Test
    fun `conflicting legacy skip modes migrate to button not automatic`() {
        prefs.edit {
            putInt("segment_skip_intro", SettingsRepository.SEGMENT_SKIP_AUTO)
            putInt("segment_skip_credits", SettingsRepository.SEGMENT_SKIP_OFF)
        }
        val repo = repo()
        assertEquals(SettingsRepository.SEGMENT_SKIP_MANUAL, repo.getSegmentSkipMode())
        assertEquals(SettingsRepository.SEGMENT_SKIP_MANUAL, prefs.getInt("segment_skip_mode", -1))
        assertFalse(prefs.contains("segment_skip_intro"))
        assertFalse(prefs.contains("segment_skip_credits"))
    }

    @Test
    fun `interface timers preserve defaults and do not require engine restart`() {
        val repo = repo()
        assertEquals(5, repo.getOsdTimeoutSeconds())
        assertEquals(5, repo.getPauseDimDelaySeconds())
        val signature = repo.getHardSettingsSignature()
        repo.setOsdTimeoutSeconds(0)
        repo.setPauseDimDelaySeconds(60)
        assertEquals(0, repo.getOsdTimeoutSeconds())
        assertEquals(60, repo.getPauseDimDelaySeconds())
        assertEquals(signature, repo.getHardSettingsSignature())
        repo.setOsdTimeoutSeconds(-1)
        repo.setPauseDimDelaySeconds(0)
        assertEquals(5, repo.getOsdTimeoutSeconds())
        assertEquals(5, repo.getPauseDimDelaySeconds())
    }

    @Test
    fun `image defaults remain independent of remembered zoom mode`() {
        val repo = repo()
        val fit = com.lunaplayer.model.ResizeMode.FIT
        val fill = com.lunaplayer.model.ResizeMode.FILL
        val scale = com.lunaplayer.model.ResizeMode.SCALE
        assertEquals(fit, repo.getDefaultResizeMode())
        assertEquals(com.lunaplayer.model.AspectRatioMode.AUTO, repo.getDefaultAspectRatioMode())
        assertFalse(repo.isVideoStatisticsEnabled())
        val signature = repo.getHardSettingsSignature()
        repo.setDefaultResizeMode(fill)
        repo.setRememberZoomEnabled(true)
        assertEquals(fill, repo.getInitialResizeMode())
        repo.setGlobalResizeMode(scale.ordinal)
        assertEquals(scale, repo.getInitialResizeMode())
        assertEquals(fill, repo.getDefaultResizeMode())
        repo.setRememberZoomEnabled(false)
        assertEquals(fill, repo.getInitialResizeMode())
        val aspect = com.lunaplayer.model.AspectRatioMode.entries.first { it != com.lunaplayer.model.AspectRatioMode.AUTO }
        repo.setDefaultAspectRatioMode(aspect)
        assertEquals(aspect, repo.getDefaultAspectRatioMode())
        repo.setZoomScalePercent(250)
        assertEquals(200, repo.getZoomScalePercent())
        repo.setVideoStatisticsEnabled(true)
        assertTrue(repo.isVideoStatisticsEnabled())
        assertEquals(signature, repo.getHardSettingsSignature())
    }

    @Test
    fun `audio memory cleanup leaves settings and viewing history intact`() {
        val repo = repo()
        assertTrue(repo.isJustPlusDubMemoryEnabled())
        repo.setJustPlusDubMemoryEnabled(false)
        repo.setAudioTrackMemoryMode(SettingsRepository.AUDIO_MEMORY_ALL)
        repo.setPreferredAudioLang("ru")
        repo.setDynamicRangeCompressionEnabled(true)
        repo.recordAudioTrackChoice("track", "Track")
        prefs.edit {
            putString(TitleDubMemory.PREF_KEY, "[]")
            putString("watch_history", "[]")
        }
        val generation = repo.audioMemoryGeneration
        repo.clearAudioMemory()
        assertTrue(repo.getAudioTrackStats().isEmpty())
        assertFalse(prefs.contains(TitleDubMemory.PREF_KEY))
        assertEquals(generation + 1, repo.audioMemoryGeneration)
        assertFalse(repo.isJustPlusDubMemoryEnabled())
        assertEquals(SettingsRepository.AUDIO_MEMORY_ALL, repo.getAudioTrackMemoryMode())
        assertEquals("ru", repo.getPreferredAudioLang())
        assertTrue(repo.isDynamicRangeCompressionEnabled())
        assertEquals("[]", prefs.getString("watch_history", null))
    }

    @Test
    fun `subtitle memory defaults on and strict language defaults off independently`() {
        val repo = repo()
        assertTrue(repo.isSubtitleMemoryEnabled())
        assertFalse(repo.isStrictSubtitleLanguageEnabled())
        repo.setSubtitleMemoryEnabled(false)
        repo.setStrictSubtitleLanguageEnabled(true)
        assertFalse(repo.isSubtitleMemoryEnabled())
        assertTrue(repo.isStrictSubtitleLanguageEnabled())
        assertEquals(SettingsRepository.SUB_AUTO_DEFAULT, repo.getSubtitleAutoMode())
    }

    @Test
    fun `manual buffer options fit displayed memory budget and preserve stored size`() {
        val repo = repo()
        val manual = repo.getTargetBufferOptions().filter { it > 0 }
        assertTrue(manual.isNotEmpty())
        assertTrue(manual.all { it <= repo.getBufferLimitMB() })
        val chosen = manual.last()
        repo.setTargetBufferMB(chosen)
        assertEquals(chosen, repo.getTargetBufferCorrectMB())
        repo.setTargetBufferMB(SettingsRepository.BUFFER_SIZE_AUTO)
        assertEquals(SettingsRepository.BUFFER_SIZE_AUTO, repo.getTargetBufferCorrectMB())
    }

    @Test
    fun `remote seek defaults preserve previous behavior and invalid values are rejected`() {
        val repo = repo()
        assertEquals(SettingsRepository.DOWN_ACTION_CONTROLS, repo.getDownButtonAction())
        assertEquals(15, repo.getSeekBackSeconds())
        assertEquals(15, repo.getSeekForwardSeconds())
        assertTrue(repo.isAdaptiveSeekEnabled())
        assertTrue(repo.isSeekAccelerationEnabled())
        assertFalse(repo.isSeekOnFirstArrowEnabled())
        val hardSignature = repo.getHardSettingsSignature()
        repo.setDownButtonAction(SettingsRepository.DOWN_ACTION_PLAYLIST)
        repo.setSeekBackSeconds(5)
        repo.setSeekForwardSeconds(30)
        repo.setAdaptiveSeekEnabled(false)
        repo.setSeekAccelerationEnabled(false)
        repo.setSeekOnFirstArrowEnabled(true)
        assertEquals(SettingsRepository.DOWN_ACTION_PLAYLIST, repo.getDownButtonAction())
        assertEquals(5, repo.getSeekBackSeconds())
        assertEquals(30, repo.getSeekForwardSeconds())
        assertFalse(repo.isAdaptiveSeekEnabled())
        assertFalse(repo.isSeekAccelerationEnabled())
        assertTrue(repo.isSeekOnFirstArrowEnabled())
        assertEquals(hardSignature, repo.getHardSettingsSignature())
        repo.setDownButtonAction(-1)
        repo.setSeekBackSeconds(0)
        repo.setSeekForwardSeconds(100)
        assertEquals(SettingsRepository.DOWN_ACTION_CONTROLS, repo.getDownButtonAction())
        assertEquals(15, repo.getSeekBackSeconds())
        assertEquals(15, repo.getSeekForwardSeconds())
    }

    @Test
    fun `clearing watch history does not remove saved sources or preferences`() {
        val repo = repo()
        repo.recordWatchHistory(HistoryEntry(HistoryEntry.KIND_FOLDER, "/series", "Series",
            "Episode", "/series/e1.mkv", 5, 10, 0))
        repo.setResumeMode(SettingsRepository.RESUME_ALWAYS)
        prefs.edit {
            putString("saved_playlists", "[]")
            putString("smb_servers", "[]")
            putString("last_channel_uri", "https://example.com/channel")
        }
        assertEquals(1, repo.getWatchHistory().size)
        repo.clearWatchHistory()
        assertTrue(repo.getWatchHistory().isEmpty())
        assertEquals("[]", prefs.getString("saved_playlists", null))
        assertEquals("[]", prefs.getString("smb_servers", null))
        assertEquals("https://example.com/channel", prefs.getString("last_channel_uri", null))
        assertEquals(SettingsRepository.RESUME_ALWAYS, repo.getResumeMode())
    }
}
