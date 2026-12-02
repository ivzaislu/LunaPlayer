package com.lunaplayer.ui

import android.net.Uri
import com.lunaplayer.model.MediaItem
import java.util.Locale

/** Отображение метаданных не изменяет URI видео или индекс серии. */
internal data class PlayerArtwork(
    val title: String?,
    val episode: String?,
    val logo: Uri?,
    val background: Uri?,
    val poster: Uri?,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null
) {
    val fallbackTitle: String?
        get() = listOfNotNull(title, episode).distinct().joinToString(" · ").takeIf { it.isNotBlank() }

    companion object {
        // Метаданные внешнего приложения — только сетевые изображения, не локальные файлы.
        fun remote(uri: Uri?): Uri? = uri?.takeIf {
            it.scheme?.lowercase(Locale.ROOT) in setOf("https", "http") &&
                !it.host.isNullOrBlank() && it.userInfo == null
        }

        fun isWideLogo(width: Int, height: Int): Boolean =
            width > 0 && height > 0 && width.toLong() * 2 >= height.toLong() * 3

        fun from(item: MediaItem): PlayerArtwork {
            val meta = item.justPlus
            val fallback = item.title ?: item.filename ?: item.uri.lastPathSegment
            if (meta == null) return PlayerArtwork(fallback, null, null, null, item.posterUri)
            val title = meta.seriesTitle?.takeIf { it.isNotBlank() } ?: fallback
            val episode = meta.episodeTitle?.takeIf { it.isNotBlank() && !it.equals(title, true) }
            val background = remote(meta.background)
            return PlayerArtwork(title, episode, remote(meta.logo), background,
                remote(item.posterUri) ?: background,
                meta.season?.takeIf { it >= 0 }, meta.episode?.takeIf { it > 0 })
        }
    }
}
