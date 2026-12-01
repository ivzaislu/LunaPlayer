package com.lunaplayer.player

import android.util.Log
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Observe actual server manifests without modifying CODECS, timestamps, tracks or network requests.
 * One instance belongs to one media source. Logging is bounded even for live playlist refreshes.
 */
internal class HlsStartupPlaylistParserFactory : HlsPlaylistParserFactory {
    private val delegate = DefaultHlsPlaylistParserFactory()
    private val masterLogged = AtomicBoolean()
    private val mediaLogged = AtomicBoolean()

    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> =
        observe(delegate.createPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?
    ): ParsingLoadable.Parser<HlsPlaylist> =
        observe(delegate.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))

    private fun observe(parser: ParsingLoadable.Parser<HlsPlaylist>): ParsingLoadable.Parser<HlsPlaylist> =
        ParsingLoadable.Parser { uri, input ->
            parser.parse(uri, input).also { playlist ->
                when (playlist) {
                    is HlsMultivariantPlaylist -> if (masterLogged.compareAndSet(false, true)) {
                        val missing = playlist.variants.count { it.format.codecs.isNullOrBlank() }
                        Log.i("LunaNetwork", "hls.master variants=${playlist.variants.size} " +
                            "missingCodecs=$missing audios=${playlist.audios.size} " +
                            "subtitles=${playlist.subtitles.size} independent=${playlist.hasIndependentSegments}")
                    }
                    is HlsMediaPlaylist -> if (mediaLogged.compareAndSet(false, true)) {
                        Log.i("LunaNetwork", "hls.media segments=${playlist.segments.size} " +
                            "targetMs=${Util.usToMs(playlist.targetDurationUs)} " +
                            "independent=${playlist.hasIndependentSegments} endTag=${playlist.hasEndTag}")
                    }
                }
            }
        }
}
