package com.lunaplayer.logic

import android.content.Context
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.model.MenuItem
import com.lunaplayer.model.PlaybackSpeed
import com.lunaplayer.viewmodel.SPEED_MENU_CUSTOM

/** Формирует быстрое меню из снимка состояния; не изменяет настройки и плеер. */
internal object PlaybackMenuLogic {
    fun speedItems(
        context: Context,
        currentSpeed: Float,
        defaultSpeed: Float,
        customSpeed: Float
    ): List<MenuItem> {
        val currentIsCustom = PlaybackSpeed.preset(currentSpeed) == null
        val defaultMark = context.getString(R.string.playback_speed_default_mark)
        val presets = PlaybackSpeed.entries.map { speed ->
            MenuItem(
                id = speed.value.toString(),
                title = speed.label,
                description = defaultMark.takeIf { PlaybackSpeed.preset(defaultSpeed) == speed },
                isSelected = PlaybackSpeed.preset(currentSpeed) == speed
            )
        }
        // Своя скорость: показываем текущую, если она не из списка, иначе сохраненную
        val customValue = if (currentIsCustom) currentSpeed else customSpeed
        val customDescription = listOfNotNull(
            PlaybackSpeed.label(customValue),
            defaultMark.takeIf { PlaybackSpeed.preset(defaultSpeed) == null }
        ).joinToString(" · ")
        return presets + MenuItem(
            id = SPEED_MENU_CUSTOM,
            title = context.getString(R.string.playback_speed_custom),
            description = customDescription,
            data = customValue,
            isSelected = currentIsCustom
        )
    }

    private fun skipModeLabel(context: Context, mode: Int): String =
        context.getString(when (mode) {
            SettingsRepository.SEGMENT_SKIP_OFF -> R.string.skip_mode_off
            SettingsRepository.SEGMENT_SKIP_AUTO -> R.string.skip_mode_auto
            else -> R.string.skip_mode_manual
        })

    fun mainItems(
        context: Context,
        audio: String,
        subtitle: String,
        audioCount: Int,
        subtitleCount: Int,
        currentSpeed: Float,
        introMode: Int,
        creditsMode: Int,
        levelingEnabled: Boolean
    ): List<MenuItem> {
        val speed = PlaybackSpeed.label(currentSpeed)
        return listOf(
            MenuItem("audio", context.getString(R.string.menu_audio_title, audioCount),
                audio, R.drawable.ic_luna_audio),
            MenuItem("subtitles", context.getString(R.string.menu_subtitle_title,
                subtitleCount), subtitle, R.drawable.ic_luna_subtitles),
            MenuItem("segments", context.getString(R.string.luna_menu_segments),
                skipModeLabel(context, introMode) + " / " +
                    skipModeLabel(context, creditsMode), R.drawable.ic_luna_menu_segments),
            MenuItem("sound", context.getString(R.string.luna_menu_sound),
                context.getString(if (levelingEnabled)
                    R.string.luna_sound_leveling_on else R.string.luna_sound_leveling_off),
                R.drawable.ic_luna_menu_sound),
            MenuItem("speed", context.getString(R.string.playback_speed), speed, R.drawable.ic_luna_menu_speed),
            MenuItem("global_settings", context.getString(R.string.menu_global_settings_title),
                context.getString(R.string.menu_global_settings_desc), R.drawable.ic_luna_library_settings)
        )
    }

    fun segmentItems(context: Context, introMode: Int, creditsMode: Int): List<MenuItem> = listOf(
        MenuItem("intro", context.getString(R.string.pref_skip_intro_mode),
            skipModeLabel(context, introMode), R.drawable.ic_luna_menu_segments),
        MenuItem("credits", context.getString(R.string.pref_skip_credits_mode),
            skipModeLabel(context, creditsMode), R.drawable.ic_luna_menu_segments)
    )

    fun segmentModeItems(context: Context, selectedMode: Int): List<MenuItem> =
        (SettingsRepository.SEGMENT_SKIP_OFF..SettingsRepository.SEGMENT_SKIP_AUTO).map { mode ->
            MenuItem(mode.toString(), skipModeLabel(context, mode),
                isSelected = mode == selectedMode)
        }

    fun soundItems(context: Context, levelingEnabled: Boolean): List<MenuItem> = listOf(
        MenuItem("off", context.getString(R.string.luna_sound_leveling_off),
            isSelected = !levelingEnabled),
        MenuItem("on", context.getString(R.string.luna_sound_leveling_on),
            context.getString(R.string.luna_sound_leveling_desc),
            isSelected = levelingEnabled)
    )
}
