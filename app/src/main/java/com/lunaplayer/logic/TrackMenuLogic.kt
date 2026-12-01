package com.lunaplayer.logic

import android.content.Context
import com.lunaplayer.R
import com.lunaplayer.model.JustPlusVoice
import com.lunaplayer.model.MenuItem
import com.lunaplayer.viewmodel.SUBTITLE_MENU_LOAD_FILE
import com.lunaplayer.viewmodel.TrackOption

/** Представление дорожек и проверка выбора. Не переключает источники и не записывает настройки. */
internal object TrackMenuLogic {
    fun audioCount(options: List<TrackOption>, voices: List<JustPlusVoice>): Int {
        val internalCount = options.count { !it.isOff }
        return if (voices.isEmpty()) internalCount else
            voices.size + if (internalCount > 1) internalCount else 0
    }

    fun audioItems(
        context: Context,
        options: List<TrackOption>,
        selectedIndex: Int,
        voices: List<JustPlusVoice>,
        currentVoiceLabel: String?
    ): List<MenuItem> {
        val external = voices.mapIndexed { index, voice ->
            MenuItem("voice:$index", voice.label,
                description = context.getString(R.string.track_external_voice),
                isSelected = voice.label == currentVoiceLabel, data = voice)
        }
        val internal = options.mapIndexed { index, option ->
            TrackLogic.trackMenuItem(option, context, index.toString(), index == selectedIndex)
        }
        return if (voices.isNotEmpty() && options.count { !it.isOff } <= 1) external else external + internal
    }

    fun subtitleItems(context: Context, options: List<TrackOption>, selectedIndex: Int): List<MenuItem> {
        val tracks = options.mapIndexed { index, option ->
            TrackLogic.trackMenuItem(option, context, index.toString(), index == selectedIndex)
        }
        return tracks + MenuItem(SUBTITLE_MENU_LOAD_FILE, context.getString(R.string.subtitle_load_file))
    }

    /** Отметка активной дорожки может измениться, но сам пункт должен остаться прежним. */
    fun containsSelection(items: List<MenuItem>, selected: MenuItem): Boolean {
        val target = selected.copy(isSelected = false)
        return items.any { it.copy(isSelected = false) == target }
    }

    /** Приоритет определяется порядком сохранённых сигнатур, а не порядком дорожек. */
    fun rememberedAudioIndex(options: List<TrackOption>, candidates: List<String>): Int? {
        for (signature in candidates) {
            val idx = options.indexOfFirst { TrackLogic.audioTrackSignature(it) == signature }
            if (idx != -1) return idx
        }
        return null
    }
}
