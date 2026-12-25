package io.github.arkmind.seedy.player

/**
 * Skips back and forward pressed in a row, added up: a held key repeats some twenty times a second, and each real seek
 * empties the decoder and opens the stream again. The first skip of a run plays at once; the ones after it only move
 * the place shown ([waiting]), until the run ends and the player goes there in one go.
 */
internal class SkipRun {
    private var to: Long? = null
    private var played: Long? = null

    /** The place shown but not played yet; null when the video is where the run leads (or there's no run). */
    val waiting: Long? get() = to.takeIf { it != played }

    /** Where the run leads after [by] more, [from] being where the video is and [last] the furthest it goes. */
    fun add(from: Long, by: Long, last: Long): Skip {
        val first = to == null
        val next = ((to ?: from) + by).coerceIn(0, last.coerceAtLeast(0))
        to = next
        if (first) played = next
        return Skip(next, first)
    }

    /** The run is over: the place still to be played, if any. */
    fun end(): Long? = waiting.also {
        to = null
        played = null
    }

    /** [now]: the first of a run, played at once. */
    data class Skip(val toMs: Long, val now: Boolean)

    companion object {
        /** Without another skip for this long, the run is over. */
        const val SettleMs = 300L

        /** After its first skip a run waits longer: a held key starts repeating after 400 to 500 ms. */
        const val FirstSettleMs = 600L

        /**
         * How far from the place asked for a skip of [byMs] may land: a picture that stands on its own (a keyframe) that
         * near starts at once, while the exact place means decoding everything from the last one, seconds of it on a TV box.
         */
        fun slackMs(byMs: Long): Long = minOf(2_000L, kotlin.math.abs(byMs) / 4)
    }
}
