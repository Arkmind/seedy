package io.github.arkmind.seedy.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.BandwidthMeter
import io.github.arkmind.seedy.core.settings.Choices
import java.util.concurrent.ConcurrentHashMap

/**
 * How fast the stream came in lately, from the time bytes were on their way: waiting for the server to convert, or for
 * the buffer to need more, says nothing about the connection. Times come from a monotonic clock.
 */
class LinkSpeed {
    private class Sample(val at: Long, val ms: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()
    private var silentMs = 0L

    /** Nothing arrives any more on an open transfer: the connection dropped, which isn't a slow one. */
    val silent: Boolean get() = silentMs >= SilentMs

    /** [bytes] came in over [ms] of transfer. */
    fun add(now: Long, ms: Long, bytes: Long) {
        if (bytes == 0L) {
            silentMs += ms
            return
        }
        // A short gap is part of how the connection does; a long one was an outage, and isn't counted.
        samples += Sample(now, ms + if (silent) 0 else silentMs, bytes)
        silentMs = 0
        while (samples.size > 1 && samples.sumOf { it.ms } - samples.first().ms >= WindowMs) samples.removeFirst()
    }

    /** Bits per second, or null until enough came in to tell. */
    fun bps(now: Long): Long? {
        while (samples.isNotEmpty() && now - samples.first().at > StaleMs) samples.removeFirst()
        val ms = samples.sumOf { it.ms }
        val bytes = samples.sumOf { it.bytes }
        if (ms <= 0 || (ms < EnoughMs && bytes < EnoughBytes)) return null
        return bytes * 8_000 / ms
    }

    companion object {
        /** The transfer time looked at: long enough that a short dip in the Wi-Fi doesn't count for much. */
        const val WindowMs = 30_000L
        const val StaleMs = 90_000L
        const val EnoughMs = 3_000L
        const val EnoughBytes = 4_000_000L
        const val SilentMs = 3_000L
    }
}

/**
 * What Auto does about the connection: when the picture stops for want of data, it asks for a stream that fits what the
 * connection carries ([cap]); once the connection has been clearly better for a while, for a better one. The server can't
 * switch without a break in the picture, so going down waits for a break that is there anyway, and going up is rare.
 * The web player follows the same rules (web/src/player/auto-quality.ts): change both.
 */
class AutoQuality(private val steps: List<Int> = Choices.Bitrates.filter { it >= Lowest }) {
    /** The most Auto asks for now; null: as good as the settings allow. */
    var cap: Int? = null
        private set

    private val link = LinkSpeed()
    /** The picture was up since the stream opened or was moved: waiting again means it ran dry. */
    private var up = false
    private var ranDry = false
    /** The transfer time spent waiting for the picture. */
    private var waitedMs = 0L
    private val dries = ArrayDeque<Long>()
    private var changedAt = 0L
    private var triedAt = Long.MIN_VALUE / 2
    private var raisedAt = Long.MIN_VALUE / 2
    private var holdMs = RaiseAfterMs

    /** What the connection carried lately, in bits per second; null until there's enough to tell. */
    fun speed(now: Long): Long? = link.bps(now)

    /** Starts with what an earlier title found out on this connection. */
    fun start(known: Int?, now: Long) {
        cap = known
        changedAt = now
    }

    /** Another stream opens, or the video goes elsewhere in it: the wait that follows isn't the connection's doing. */
    fun moved() {
        up = false
        ranDry = false
        waitedMs = 0
    }

    /** What came in, whatever the player is doing. */
    fun received(now: Long, ms: Long, bytes: Long) {
        if (ms > 0 || bytes > 0) link.add(now, ms, bytes)
        if (!up) waitedMs += ms
    }

    /**
     * Told a few times a second while the video should play: [waiting] for data or not, what the stream takes ([need])
     * and the most the settings allow ([most]), in bits per second. [canRaise]: a better stream is worth asking for, not
     * when the file already plays as it is. The new most to ask for, or null to stay.
     */
    fun next(now: Long, waiting: Boolean, need: Long, most: Int, canRaise: Boolean = true): Int? {
        if (!waiting) {
            up = true
            ranDry = false
            waitedMs = 0
            return if (canRaise) raise(now, need, most) else null
        }
        if (up) {
            up = false
            ranDry = true
            waitedMs = 0
            dries += now
        }
        if (!ranDry && waitedMs < PatienceMs) return null
        return lower(now, need, most)
    }

    private fun lower(now: Long, need: Long, most: Int): Int? {
        if (now - triedAt < RetryMs || link.silent) return null
        val speed = link.bps(now) ?: return null
        while (dries.isNotEmpty() && now - dries.first() > DriesMs) dries.removeFirst()
        val less = need * 95 / 100
        val fits = steps.firstOrNull { it <= speed * 8 / 10 } ?: steps.last()
        val to = when {
            fits < less -> fits
            // It should fit, yet keeps running dry (a file with heavy scenes, a connection that comes and goes).
            dries.size >= Dries -> steps.firstOrNull { it < less }
            else -> null
        }
        return to?.takeIf { it < minOf(cap ?: Int.MAX_VALUE, most) }
    }

    private fun raise(now: Long, need: Long, most: Int): Int? {
        val from = cap ?: return null
        if (from >= most || now - maxOf(changedAt, triedAt, dries.lastOrNull() ?: changedAt) < holdMs) return null
        // The stream takes less than it may: it's already as good as it gets.
        if (need < from * 8L / 10) return null
        val speed = link.bps(now) ?: return null
        val to = minOf(steps.firstOrNull { it <= speed * 65 / 100 } ?: return null, most)
        return to.takeIf { it >= from * 3L / 2 || (it == most && it > from) }
    }

    /** The stream now plays at most at [to]. */
    fun changed(to: Int, now: Long) {
        if (to < (cap ?: Int.MAX_VALUE)) {
            // Going up was too much: it waits longer before it tries again.
            if (now - raisedAt < RaiseFailedMs) holdMs = minOf(holdMs * 2, RaiseAtMostMs)
        } else {
            raisedAt = now
        }
        cap = to.takeIf { it < steps.first() }
        changedAt = now
        dries.clear()
        moved()
    }

    /** The server gave no other stream: this one goes on as [was], and it's asked again a little later. */
    fun refused(was: Int?, now: Long) {
        cap = was
        triedAt = now
    }

    companion object {
        /** Below this the picture isn't worth it: it rather waits. */
        const val Lowest = 1_000_000
        /** Opening or seeking, data coming in all this time without a picture yet. */
        const val PatienceMs = 5_000L
        const val RetryMs = 15_000L
        /** This many times dry in this long is too often, whatever the connection seems to carry. */
        const val Dries = 3
        const val DriesMs = 180_000L
        const val RaiseAfterMs = 120_000L
        const val RaiseFailedMs = 300_000L
        const val RaiseAtMostMs = 1_800_000L
        /** What was found out on a connection holds for the titles started within this long. */
        const val KnownMs = 3_600_000L

        /** The widest picture worth converting to at [bps]: fewer, cleaner pixels rather than a blocky full picture. */
        fun widthFor(bps: Int): Int? = when {
            bps >= 5_000_000 -> null
            bps >= 2_000_000 -> 1280
            else -> 854
        }

        private val found = ConcurrentHashMap<String, Pair<Int, Long>>()

        /** What Auto came down to on this [connection] (a server on a network), while it's recent. */
        fun known(connection: String?, now: Long): Int? =
            connection?.let { found[it] }?.takeIf { now - it.second < KnownMs }?.first

        fun remember(connection: String?, cap: Int?, now: Long) {
            if (connection == null) return
            if (cap == null) found.remove(connection) else found[connection] = cap to now
        }
    }
}

/** Counts what the player downloads and how long it takes, on the loading threads; [inner] keeps ExoPlayer's own estimate. */
@OptIn(UnstableApi::class)
class LinkMeter(private val inner: BandwidthMeter, private val clock: () -> Long = SystemClock::elapsedRealtime) :
    BandwidthMeter by inner, TransferListener {
    private val innerListener = inner.transferListener
    private var open = 0
    private var since = 0L
    private var ms = 0L
    private var bytes = 0L

    override fun getTransferListener(): TransferListener = this

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        innerListener?.onTransferInitializing(source, dataSpec, isNetwork)
    }

    /** The server answered: a conversion's wait for its next piece comes before this. */
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        innerListener?.onTransferStart(source, dataSpec, isNetwork)
        if (isNetwork) synchronized(this) { if (open++ == 0) since = clock() }
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        innerListener?.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
        if (isNetwork) synchronized(this) { bytes += bytesTransferred }
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        innerListener?.onTransferEnd(source, dataSpec, isNetwork)
        if (isNetwork) synchronized(this) {
            if (open > 0 && --open == 0) ms += clock() - since
        }
    }

    /** The transfer time and the bytes since it was last asked. */
    @Synchronized
    fun take(): Pair<Long, Long> {
        if (open > 0) {
            val now = clock()
            ms += now - since
            since = now
        }
        return (ms to bytes).also {
            ms = 0
            bytes = 0
        }
    }
}
