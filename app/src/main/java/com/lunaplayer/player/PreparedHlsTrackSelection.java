package com.lunaplayer.player;

import android.util.Log;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.util.Clock;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.source.chunk.MediaChunk;
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator;
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import com.google.common.collect.ImmutableList;
import java.util.List;

/**
 * Preserve an eligible video variant already fetched for HLS track discovery.
 * Media3 1.11.1 resets the primary sample queue on the first selection if it
 * differs from the preparation chunk. Only bias that initial adaptive decision.
 */
@UnstableApi
final class PreparedHlsTrackSelection extends AdaptiveTrackSelection {
    static final class Factory extends AdaptiveTrackSelection.Factory {
        @Override
        protected AdaptiveTrackSelection createAdaptiveTrackSelection(
                TrackGroup group, int[] tracks, int type, BandwidthMeter bandwidthMeter,
                ImmutableList<AdaptationCheckpoint> checkpoints) {
            if (group.type != C.TRACK_TYPE_VIDEO) {
                return super.createAdaptiveTrackSelection(group, tracks, type, bandwidthMeter, checkpoints);
            }
            return new PreparedHlsTrackSelection(group, tracks, type, bandwidthMeter, checkpoints);
        }
    }

    private Format preferred;

    PreparedHlsTrackSelection(
            TrackGroup group, int[] tracks, int type, BandwidthMeter bandwidthMeter,
            List<AdaptationCheckpoint> checkpoints) {
        super(group, tracks, type, bandwidthMeter,
                DEFAULT_MIN_DURATION_FOR_QUALITY_INCREASE_MS,
                DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS,
                DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
                DEFAULT_MAX_WIDTH_TO_DISCARD,
                DEFAULT_MAX_HEIGHT_TO_DISCARD,
                DEFAULT_BANDWIDTH_FRACTION,
                DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE,
                checkpoints, Clock.DEFAULT);
    }

    @Override
    public void updateSelectedTrack(long playbackPositionUs, long bufferedDurationUs,
            long availableDurationUs, List<? extends MediaChunk> queue,
            MediaChunkIterator[] mediaChunkIterators) {
        preferred = null;
        if (getSelectionReason() == C.SELECTION_REASON_UNKNOWN && !queue.isEmpty()) {
            MediaChunk chunk = queue.get(queue.size() - 1);
            Format manifest = chunk.trackFormat;
            // Do not touch DASH, fixed/manual selections, or a previous adaptive
            // selection. HLS preparation chunks carry the manifest MIME and UNKNOWN.
            if (chunk.trackSelectionReason == C.SELECTION_REASON_UNKNOWN
                    && MimeTypes.APPLICATION_M3U8.equals(manifest.containerMimeType)) {
                int candidate = C.INDEX_UNSET;
                for (int i = 0; i < length(); i++) {
                    if (matchesVariant(manifest, getFormat(i))) {
                        if (candidate != C.INDEX_UNSET) {
                            candidate = C.INDEX_UNSET; // ambiguous, use stock behavior
                            break;
                        }
                        candidate = i;
                    }
                }
                if (candidate != C.INDEX_UNSET
                        && !isTrackExcluded(candidate, Clock.DEFAULT.elapsedRealtime())) {
                    preferred = getFormat(candidate);
                }
            }
        }
        try {
            super.updateSelectedTrack(playbackPositionUs, bufferedDurationUs, availableDurationUs,
                    queue, mediaChunkIterators);
            if (preferred != null) {
                Log.i("LunaNetwork", "hls.preparedSelection: retained="
                        + (getSelectedFormat() == preferred) + " preparedBitrate="
                        + preferred.bitrate + " selectedBitrate=" + getSelectedFormat().bitrate);
            }
        } finally {
            // Subsequent decisions use the original Media3 algorithm and thresholds.
            preferred = null;
        }
    }

    static boolean matchesVariant(Format manifest, Format exposed) {
        // HLS derives exposed formats from parsed samples, so object equality is not
        // sufficient. IDs and manifest bitrates/dimensions are preserved by deriveFormat.
        return manifest.id != null && manifest.id.equals(exposed.id)
                && manifest.bitrate > 0 && manifest.bitrate == exposed.bitrate
                && manifest.width == exposed.width && manifest.height == exposed.height;
    }

    @Override
    protected boolean canSelectFormat(Format format, int trackBitrate, long effectiveBitrate) {
        Format candidate = preferred;
        if (candidate != null
                && super.canSelectFormat(candidate, candidate.bitrate, effectiveBitrate)) {
            return format == candidate;
        }
        // If the preparation bitrate is no longer sustainable, retain normal fallback.
        return super.canSelectFormat(format, trackBitrate, effectiveBitrate);
    }
}
