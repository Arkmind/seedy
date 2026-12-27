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

    /** The same over the last [over] of transfer only, when that's less: a connection that just got slower. */
    fun atWorst(now: Long, over: Long = LatelyMs): Long? {
        val all = bps(now) ?: return null
        var ms = 0L
        var bytes = 0L
        for (s in samples.asReversed()) {
            ms += s.ms
            bytes += s.bytes
            if (ms >= over) return minOf(all, bytes * 8_000 / ms)
        }
        return all
    }

    companion object {
        /** The transfer time looked at: long enough that a short dip in the Wi-Fi doesn't count for much. */
        const val WindowMs = 30_000L
        const val LatelyMs = 5_000L
        const val StaleMs = 90_000L
        const val EnoughMs = 3_000L
        const val EnoughBytes = 4_000_000L
        const val SilentMs = 3_000L
    }
}

/**
 * What Auto does about the connection: when what's loaded ahead runs out, it asks for a stream that fits what the
 * connection carries ([cap]); once the connection has been clearly better for a while, for a better one. It settles: a
 * better stream that turned out too much sends it back to the one that worked, and isn't tried again unless the
 * connection got better still. The web player follows the same rules (web/src/player/auto-quality.ts): change both.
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
    private var triedAt = Long.MIN_VALUE / 2
    private var holdMs = RaiseAfterMs
    /** How long it has played without running dry or changing; a pause starts it over (what came in before it is old). */
    private var steadyMs = 0L
    private var toldAt = 0L
    /** Since when little is loaded ahead and it's getting less, and how much there was. */
    private var slowSince: Long? = null
    private var slowAheadMs = 0L
    /** The last time it went up: when, from what, and what the connection seemed to carry. */
    private var raisedAt = Long.MIN_VALUE / 2
    private var raisedFrom = 0
    private var raisedSpeed = 0L
    /** What it went up to that was too much, when that showed, and what the connection had seemed to carry. */
    private var tooMuch = Int.MAX_VALUE
    private var tooMuchAt = 0L
    private var tooMuchSpeed = 0L

    /** What the connection carries, in bits per second; null until there's enough to tell. */
    fun speed(now: Long): Long? = link.atWorst(now, SlowMs)

    /** Starts with what an earlier title found out on this connection. */
    fun start(known: Int?, now: Long) {
        cap = known
        toldAt = now
        steadyMs = 0
    }

    /** Another stream opens, or the video goes elsewhere in it: the wait that follows isn't the connection's doing. */
    fun moved() {
        up = false
        ranDry = false
        waitedMs = 0
        slowSince = null
    }

    /** What came in, whatever the player is doing. */
    fun received(now: Long, ms: Long, bytes: Long) {
        if (ms > 0 || bytes > 0) link.add(now, ms, bytes)
        if (!up) waitedMs += ms
    }

    /**
     * Told a few times a second while the video should play: [waiting] for data or not, what the stream takes ([need])
     * and the most the settings allow ([most]), in bits per second. [canRaise]: a better stream is worth asking for, not
     * when the file already plays as it is. [aheadMs]: what's loaded past the picture. The new most to ask for, or null
     * to stay. [file]: what the file takes, when only the limit keeps the server from sending it as it is.
     */
    fun next(now: Long, waiting: Boolean, need: Long, most: Int, canRaise: Boolean = true, aheadMs: Long = Long.MAX_VALUE, file: Long? = null): Int? {
        val since = now - toldAt
        toldAt = now
        if (!waiting) {
            up = true
            ranDry = false
            waitedMs = 0
            steadyMs = if (since > PausedMs) 0 else steadyMs + since
            // (What came in before it began to run out would make the connection look better than it is.)
            if (runningOut(now, need, aheadMs)) lower(now, need, most, SlowMs)?.let { return it }
            return if (canRaise) raise(now, need, most, file) else null
        }
        if (up) {
            up = false
            ranDry = true
            waitedMs = 0
            steadyMs = 0
            dries += now
        }
        if (!ranDry && waitedMs < PatienceMs) return null
        return lower(now, need, most)
    }

    /** Little is loaded ahead and it's getting less, as the stream takes more than comes in: it's about to run dry. */
    private fun runningOut(now: Long, need: Long, aheadMs: Long): Boolean {
        val since = slowSince
        if (since == null || aheadMs >= slowAheadMs) {
            slowSince = now.takeIf { aheadMs < LowMs }
            slowAheadMs = aheadMs
            return false
        }
        val speed = link.atWorst(now, SlowMs)
        return now - since >= SlowMs && speed != null && speed < need * 95 / 100
    }

    private fun lower(now: Long, need: Long, most: Int, over: Long = LinkSpeed.LatelyMs): Int? {
        if (now - triedAt < RetryMs || link.silent) return null
        val speed = link.atWorst(now, over) ?: return null
        while (dries.isNotEmpty() && now - dries.first() > DriesMs) dries.removeFirst()
        val less = need * 95 / 100
        val fits = steps.firstOrNull { it <= speed * 8 / 10 } ?: steps.last()
        val to = when {
            // Going up was too much: back to what worked, or lower.
            now - raisedAt < RaiseFailedMs && raisedFrom < less -> minOf(fits, raisedFrom)
            fits < less -> fits
            // It should fit, yet keeps running dry (a file with heavy scenes, a connection that comes and goes).
            dries.size >= Dries -> steps.firstOrNull { it < less }
            else -> null
        }
        return to?.takeIf { it < minOf(cap ?: Int.MAX_VALUE, most) }
    }

    private fun raise(now: Long, need: Long, most: Int, file: Long?): Int? {
        val from = cap ?: return null
        if (from >= most || steadyMs < holdMs) return null
        // The stream takes less than it may: it's already as good as it gets.
        if (need < from * 8L / 10) return null
        val speed = link.atWorst(now) ?: return null
        val below = if (now - tooMuchAt < RaiseAtMostMs && speed < tooMuchSpeed * 3 / 2) tooMuch else Int.MAX_VALUE
        val rates = listOf(most) + steps.filter { it < most }
        // The lowest limit that lets the file through as it is: it takes its own rate then, not all it may.
        val whole = file?.takeIf { it > from }?.let { f -> rates.lastOrNull { it >= f } }
        // (Played faster, everything takes more.)
        val carried = speed * 100 / RaiseMarginPercent * from / maxOf(need, from.toLong())
        return rates.firstOrNull { it in (from + 1) until below && it <= (whole ?: most) && (if (it == whole) file else it.toLong()) <= carried }
    }

    /** The stream now plays at most at [to]. */
    fun changed(to: Int, now: Long) {
        val was = cap ?: Int.MAX_VALUE
        if (to >= was) {
            raisedAt = now
            raisedFrom = was
            raisedSpeed = link.bps(now) ?: 0
        } else if (now - raisedAt < RaiseFailedMs) {
            // Going up was too much: it waits longer before it tries again, and not that far.
            holdMs = minOf(holdMs * 2, RaiseAtMostMs)
            tooMuch = was
            tooMuchAt = now
            tooMuchSpeed = raisedSpeed
            raisedAt = Long.MIN_VALUE / 2
        } else {
            // The last time it went up did work.
            holdMs = RaiseAfterMs
        }
        cap = to.takeIf { it < steps.first() }
        steadyMs = 0
        dries.clear()
        moved()
    }

    /** The server gave no other stream: this one goes on as [was], and it's asked again a little later. */
    fun refused(was: Int?, now: Long) {
        cap = was
        triedAt = now
        steadyMs = 0
        // A better one that never came says nothing about the connection.
        raisedAt = Long.MIN_VALUE / 2
    }

    companion object {
        /** Below this the picture isn't worth it: it rather waits. */
        const val Lowest = 1_000_000
        /** Opening or seeking, data coming in all this time without a picture yet. */
        const val PatienceMs = 5_000L
        const val RetryMs = 15_000L
        /** Less than this loaded ahead, and getting less for [SlowMs]: another stream while there's time. */
        const val LowMs = 15_000L
        const val SlowMs = 3_000L
        /** Not told anything for this long: it was paused. */
        const val PausedMs = 5_000L
        /** This many times dry in this long is too often, whatever the connection seems to carry. */
        const val Dries = 3
        const val DriesMs = 180_000L
        const val RaiseAfterMs = 120_000L
        const val RaiseFailedMs = 300_000L
        const val RaiseAtMostMs = 1_800_000L
        /** What the connection must carry for a better stream, over what that one takes. */
        const val RaiseMarginPercent = 120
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
