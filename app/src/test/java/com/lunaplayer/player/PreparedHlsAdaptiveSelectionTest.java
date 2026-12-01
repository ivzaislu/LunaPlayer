package com.lunaplayer.player;

import android.net.Uri;
import android.os.Handler;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.source.chunk.MediaChunk;
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import androidx.media3.exoplayer.trackselection.TrackSelection;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.assertEquals;

@UnstableApi
@RunWith(RobolectricTestRunner.class)
public class PreparedHlsAdaptiveSelectionTest {
    private final Format low = variant("0", 406000, 426, 240);
    private final Format high = variant("1", 2892000, 1280, 720);

    private static Format variant(String id, int bitrate, int width, int height) {
        return new Format.Builder().setId(id).setContainerMimeType(MimeTypes.APPLICATION_M3U8)
                .setSampleMimeType(MimeTypes.VIDEO_H264).setPeakBitrate(bitrate)
                .setWidth(width).setHeight(height).build();
    }

    private PreparedHlsTrackSelection selection(long bandwidth) {
        BandwidthMeter meter = new BandwidthMeter() {
            @Override public long getBitrateEstimate() { return bandwidth; }
            @Override public TransferListener getTransferListener() { return null; }
            @Override public void addEventListener(Handler h, EventListener l) {}
            @Override public void removeEventListener(EventListener l) {}
        };
        return new PreparedHlsTrackSelection(new TrackGroup("video", low, high),
                new int[]{0, 1}, TrackSelection.TYPE_UNSET, meter, Collections.emptyList());
    }

    private MediaChunk preparation(Format manifest) {
        return new MediaChunk(new ByteArrayDataSource(new byte[]{1}),
                new DataSpec(Uri.parse("https://example.com/segment.ts")), manifest,
                C.SELECTION_REASON_UNKNOWN, null, 0, 6_000_000, 0, null) {
            @Override public boolean isLoadCompleted() { return true; }
            @Override public void cancelLoad() {}
            @Override public void load() {}
        };
    }

    private void update(PreparedHlsTrackSelection selection, Format manifest, long bufferUs) {
        selection.updateSelectedTrack(0, bufferUs, C.TIME_UNSET,
                Collections.singletonList(preparation(manifest)),
                new MediaChunkIterator[]{MediaChunkIterator.EMPTY, MediaChunkIterator.EMPTY});
    }

    @Test public void initialSelectionRetainsPreparedVariantThenAdaptsNormally() {
        PreparedHlsTrackSelection selection = selection(10_000_000);
        update(selection, low, 0);
        assertEquals(low, selection.getSelectedFormat());
        update(selection, low, 20_000_000);
        assertEquals(high, selection.getSelectedFormat());
    }

    @Test public void noPreferenceWithoutPreparationChunkOrWithInsufficientBandwidth() {
        PreparedHlsTrackSelection empty = selection(10_000_000);
        empty.updateSelectedTrack(0, 0, C.TIME_UNSET, Collections.emptyList(),
                new MediaChunkIterator[]{MediaChunkIterator.EMPTY, MediaChunkIterator.EMPTY});
        assertEquals(high, empty.getSelectedFormat());
        PreparedHlsTrackSelection slow = selection(1_000_000);
        update(slow, high, 0);
        assertEquals(low, slow.getSelectedFormat());
    }

    @Test public void nonHlsChunkDoesNotBiasSelection() {
        PreparedHlsTrackSelection selection = selection(10_000_000);
        update(selection, low.buildUpon().setContainerMimeType("application/dash+xml").build(), 0);
        assertEquals(high, selection.getSelectedFormat());
    }
}
