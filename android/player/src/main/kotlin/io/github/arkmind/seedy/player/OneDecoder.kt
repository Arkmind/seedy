package io.github.arkmind.seedy.player

import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer

/**
 * One video at a time holds a decoder (a TV box often has a single one for 4K), and putting a player away doesn't freeze
 * the page behind it. Stopping a player frees its decoder on the player's own thread; the rest of its release makes the
 * main thread wait for that thread, so it comes a moment later, or as soon as another player is about to need a decoder.
 * Main thread only.
 */
internal object OneDecoder {
    /** Long enough for the page behind to draw, its transition included. */
    private const val ReleaseAfterMs = 1_500L

    private val handler = Handler(Looper.getMainLooper())
    private val finish = Runnable { free() }
    private val leaving = mutableListOf<ExoPlayer>()
    private var putAway: (() -> Unit)? = null

    /** A player opens: the one before it, if it's still there, is put away with its [release]. */
    fun take(release: () -> Unit) {
        val before = putAway
        putAway = release
        before?.invoke()
    }

    /** [exo] is done (its owner took it with [release]): it stops now and is released a little later. */
    fun give(exo: ExoPlayer, release: () -> Unit) {
        if (putAway === release) putAway = null
        exo.stop()
        leaving += exo
        handler.removeCallbacks(finish)
        handler.postDelayed(finish, ReleaseAfterMs)
    }

    /** Before a player prepares: the ones that left are released for good, their decoders with them. */
    fun free() {
        handler.removeCallbacks(finish)
        for (exo in leaving) exo.release()
        leaving.clear()
    }
}
