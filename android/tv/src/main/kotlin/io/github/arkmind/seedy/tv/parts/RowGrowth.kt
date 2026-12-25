package io.github.arkmind.seedy.tv.parts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The cards of a row as the remote passes: the one under it grows, those after it make room. Only what's drawn moves:
 * the cards stay laid out at rest, in a row as tall as a grown one. (With sizes that change, each frame measures the
 * card and its texts, its row and the list of rows again.) To be read where layers are placed (`graphicsLayer { }`).
 */
@Stable
internal class RowGrowth(private val scope: CoroutineScope) {
    /** The cards not at rest: the one under the remote and those it just left. */
    private val grown = mutableStateListOf<GrowingCard>()

    /** 0 with every card at rest, 1 with the remote on one; it stays 1 from card to card. */
    val any: Float
        get() {
            var sum = 0f
            for (i in grown.indices) sum += grown[i].size
            return sum.coerceIn(0f, 1f)
        }

    /** How much the cards before [card] have grown, in all: what it moves over by. */
    fun before(card: GrowingCard): Float {
        var sum = 0f
        for (i in grown.indices) if (grown[i].index < card.index) sum += grown[i].size
        return sum
    }

    /** The remote is on [card] ([on]), or left it. */
    fun grow(card: GrowingCard, on: Boolean) {
        if (on) add(card) else if (card !in grown) return
        scope.launch {
            card.animated.animateTo(if (on) 1f else 0f, Pace)
            // Not when the remote came back meanwhile: that stops this one.
            if (!on) grown.remove(card)
        }
    }

    internal fun add(card: GrowingCard) {
        if (card !in grown) grown.add(card)
    }

    internal fun remove(card: GrowingCard) {
        grown.remove(card)
    }

    private companion object {
        /** `animateDpAsState`'s, to a hundredth of the way. */
        val Pace = spring(visibilityThreshold = 0.01f)
    }
}

/** A card's place in its [RowGrowth]; [size] goes from 0 (at rest) to 1 (under the remote). */
@Stable
internal class GrowingCard(index: Int, grown: Boolean) {
    var index by mutableIntStateOf(index)
    var focused by mutableStateOf(false)
    internal val animated = Animatable(if (grown) 1f else 0f)
    val size: Float get() = animated.value
}

@Composable
internal fun rememberRowGrowth(): RowGrowth {
    val scope = rememberCoroutineScope()
    return remember { RowGrowth(scope) }
}

/** The [index]th card of [row]; [grown] has it full size from the start, before the remote lands on it. */
@Composable
internal fun rememberGrowingCard(row: RowGrowth, index: Int, grown: Boolean): GrowingCard {
    val card = remember(row) { GrowingCard(index, grown).also { if (grown) row.add(it) } }
    // Another card may have left the row.
    card.index = index
    DisposableEffect(card) { onDispose { row.remove(card) } }
    // The remote landed somewhere else after all.
    if (grown) DisposableEffect(card) { onDispose { if (!card.focused) row.grow(card, false) } }
    return card
}
