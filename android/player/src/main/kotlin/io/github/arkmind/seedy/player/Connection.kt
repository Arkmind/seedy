package io.github.arkmind.seedy.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/**
 * How the player rides out a weak or dropped connection: a deeper buffer than ExoPlayer's, a longer wait before going
 * on after running dry, and reconnecting where it stood when the stream breaks (Wi-Fi dropping, the server restarting).
 */
object Connection {
    /**
     * Read ahead two minutes, kept topped up (ExoPlayer keeps 50 s), so a dip in the Wi-Fi or a server restart plays
     * from the buffer. The memory it may use still caps it ([bufferBytes]): a 4K remux keeps its few seconds.
     */
    const val BufferMs = 120_000

    /** To start, and after a seek: as soon as 1 s is in (ExoPlayer's own). */
    const val StartMs = 1_000

    /**
     * After running dry while playing: 10 s in before going on. ExoPlayer waits 2 s, which on a connection a little
     * slower than the stream froze the picture every few seconds.
     */
    const val RebufferMs = 10_000

    /**
     * The waits between reconnect attempts once ExoPlayer's own retries gave up: close together at first, then every
     * 15 s (so the picture is back soon after the line), well over a minute and a half in all, more than a server
     * restart takes.
     */
    val ReconnectDelaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L, 8_000L) + List(6) { 15_000L }

    /** Playing this long without a hitch refills the reconnect attempts. */
    const val SteadyMs = 30_000L

    /**
     * Past this since the stream first broke, Seedy says the server can't be reached instead of trying on (each attempt
     * at a file played as it is includes ExoPlayer's own retries, which can take half a minute against a dead line).
     */
    const val GiveUpMs = 180_000L

    /**
     * The memory the buffer may take on a device whose apps get [heapMb] MB: half of it. ExoPlayer's own 138 MB is most
     * of what a small TV box gives an app, and the rest of Seedy needs some too. At least 32 MB, at most ExoPlayer's own.
     */
    @OptIn(UnstableApi::class)
    fun bufferBytes(heapMb: Int): Int {
        val most = DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE + DefaultLoadControl.DEFAULT_AUDIO_BUFFER_SIZE
        return (heapMb * 1024L * 1024L / 2).coerceIn(32L * 1024 * 1024, most.toLong()).toInt()
    }

    /** To start a stream Auto came down to: enough that a busy scene at its start doesn't run it dry again. */
    const val CushionMs = 4_000

    @OptIn(UnstableApi::class)
    fun loadControl(context: Context): CushionedLoadControl = CushionedLoadControl(
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(BufferMs, BufferMs, StartMs, RebufferMs)
            .setTargetBufferBytes(bufferBytes(context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 0))
            .build(),
    )

    /**
     * The player lost the server: no answer, the connection dropping, or the proxy in front of the server saying it's
     * gone ([httpStatus] 502–504, while it restarts). Not an answer from the server itself, like a failed conversion.
     */
    fun lost(errorCode: Int, httpStatus: Int? = null): Boolean =
        errorCode in NetworkErrors || (errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && httpStatus in 502..504)

    val NetworkErrors = setOf(
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT,
    )
}

/**
 * [inner], waiting for [Connection.CushionMs] to be in before it starts while [cushion] is on. A stream that hands over to
 * a lighter one ([handover]) waits no longer than that either, should it run out before the next one is there.
 */
@OptIn(UnstableApi::class)
class CushionedLoadControl(private val inner: LoadControl) : LoadControl {
    /** Set by the player, read on ExoPlayer's playback thread. */
    @Volatile
    var cushion = false

    @Volatile
    var handover = false

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val enough = parameters.bufferedDurationUs >= Connection.CushionMs * 1_000L * parameters.playbackSpeed
        if (handover && enough) return true
        if (!inner.shouldStartPlayback(parameters)) return false
        // (With the buffer full, or all of it in, there's nothing more to wait for.)
        return !cushion || enough || !inner.shouldContinueLoading(parameters)
    }

    override fun onPrepared(playerId: PlayerId) = inner.onPrepared(playerId)
    override fun onTracksSelected(parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection?>) =
        inner.onTracksSelected(parameters, trackGroups, trackSelections)
    override fun onStopped(playerId: PlayerId) = inner.onStopped(playerId)
    override fun onReleased(playerId: PlayerId) = inner.onReleased(playerId)
    override fun getAllocator(playerId: PlayerId): Allocator = inner.getAllocator(playerId)
    override fun getBackBufferDurationUs(playerId: PlayerId): Long = inner.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = inner.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean = inner.shouldContinueLoading(parameters)
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long): Boolean =
        inner.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
}

/**
 * The reconnect attempts of one video: spent one at a time, for [Connection.GiveUpMs] at most since the stream first
 * broke, and refilled by [Connection.SteadyMs] of steady playback. Times come from a monotonic clock.
 */
class Reconnects(
    private val delaysMs: List<Long> = Connection.ReconnectDelaysMs,
    private val steadyMs: Long = Connection.SteadyMs,
    private val giveUpMs: Long = Connection.GiveUpMs,
) {
    var spent = 0
        private set
    private var lostAt = -1L
    private var steadySince = -1L

    /** The wait before the next attempt, or null once it's time to give up. */
    fun next(now: Long): Long? {
        if (lostAt < 0) lostAt = now
        if (now - lostAt > giveUpMs) return null
        return delaysMs.getOrNull(spent)?.also { spent++ }
    }

    /** Told a few times a second whether the video is playing. */
    fun playing(playing: Boolean, now: Long) {
        if (!playing) {
            steadySince = -1
            return
        }
        if (steadySince < 0) steadySince = now
        else if (now - steadySince >= steadyMs) {
            spent = 0
            lostAt = -1
        }
    }

    fun reset() {
        spent = 0
        lostAt = -1
        steadySince = -1
    }
}
