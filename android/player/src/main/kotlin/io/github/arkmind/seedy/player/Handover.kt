package io.github.arkmind.seedy.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.source.ClippingMediaPeriod
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.Allocator

/**
 * A stream that can hand over to another one of the same title without a break. Once it's [cut] where it has loaded up
 * to, ExoPlayer plays it to there while it already loads the next one in its playlist, which starts [fromMs] that same
 * place, and goes from one to the other as between two tracks of an album. Both keep the title's own times and length.
 * [prepared] hears of its tracks, on ExoPlayer's playback thread, before any is chosen.
 */
@OptIn(UnstableApi::class)
class HandoverSource(
    source: MediaSource,
    private val fromMs: Long? = null,
    private val prepared: ((TrackGroupArray) -> Unit)? = null,
) : WrappingMediaSource(source) {
    private val periods = mutableListOf<ClippingMediaPeriod>()
    private var whole: Timeline? = null
    private var endUs = C.TIME_END_OF_SOURCE

    /** Ends it at [atMs]; on ExoPlayer's playback thread. */
    fun cut(atMs: Long) {
        endUs = atMs * 1000
        periods.forEach { it.updateClipping(0, endUs) }
        whole?.let { refreshSourceInfo(Cut(it)) }
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod {
        val period = super.createPeriod(id, allocator, startPositionUs)
        return ClippingMediaPeriod(prepared?.let { Announced(period, it) } ?: period, false, 0, endUs).also { periods += it }
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        periods.remove(mediaPeriod)
        val inner = (mediaPeriod as ClippingMediaPeriod).mediaPeriod
        super.releasePeriod((inner as? Announced)?.period ?: inner)
    }

    override fun onChildSourceInfoRefreshed(newTimeline: Timeline) {
        whole = newTimeline
        refreshSourceInfo(Cut(newTimeline))
    }

    private inner class Cut(timeline: Timeline) : ForwardingTimeline(timeline) {
        private val end = endUs

        override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period =
            super.getPeriod(periodIndex, period, setIds).also { if (end != C.TIME_END_OF_SOURCE) it.durationUs = end }

        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window =
            super.getWindow(windowIndex, window, defaultPositionProjectionUs).also { if (fromMs != null) it.defaultPositionUs = fromMs * 1000 }
    }

    /** [period], telling its tracks as soon as they're known. */
    private class Announced(val period: MediaPeriod, private val tell: (TrackGroupArray) -> Unit) : MediaPeriod by period {
        override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) = period.prepare(
            object : MediaPeriod.Callback {
                override fun onPrepared(mediaPeriod: MediaPeriod) {
                    tell(period.trackGroups)
                    callback.onPrepared(this@Announced)
                }

                override fun onContinueLoadingRequested(source: MediaPeriod) = callback.onContinueLoadingRequested(this@Announced)
            },
            positionUs,
        )

        override fun continueLoading(loadingInfo: LoadingInfo): Boolean = period.continueLoading(loadingInfo)
        override fun setUsesStreamPrerollFlags() = period.setUsesStreamPrerollFlags()
    }
}

/** The stream that takes over from the one playing once that one ends, at [atMs]. */
class Handover(val stream: ActiveStream, val source: HandoverSource, val atMs: Long, val was: Int?) {
    /** The sound track to play in it, when it's a file with several. */
    @Volatile
    var audio: TrackSelectionOverride? = null
}
