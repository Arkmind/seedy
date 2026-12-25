package io.github.arkmind.seedy.tv.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * A page made a piece a frame. All of it at once takes a TV's processor several frames, and the screen stands still
 * meanwhile; in pieces, each fits in its own.
 */

/** Whoever waits for a turn gets one a frame, in the order they asked. */
@Stable
internal class Turns {
    private val line = Mutex()

    /** Runs [change] at the start of a frame no one else changes: what it brings is composed in that same frame. */
    suspend fun next(change: () -> Unit) = line.withLock { withFrameNanos { change() } }

    /** [content], once its turn comes. The pieces of a column ask from the top down, so none moves another. */
    @Composable
    fun Piece(content: @Composable () -> Unit) {
        var here by remember { mutableStateOf(false) }
        if (here) content() else LaunchedEffect(Unit) { next { here = true } }
    }
}

/** How much of a list is made: a few more at each turn. Another list starts again from none. */
@Stable
internal class Made {
    private var state by mutableStateOf<Pair<Any?, Int>>(null to 0)

    /** How many of [list] are made: past any number once those in view are. */
    fun of(list: Any?): Int = state.let { (l, n) -> if (l == list) n else 0 }

    fun whole(list: Any?): Boolean = of(list) == Int.MAX_VALUE

    /** Makes the first [inView] of [list] by [step] a turn; the others come as the list is scrolled. */
    suspend fun make(list: Any?, inView: Int, step: Int, turns: Turns) {
        if (inView == 0) return
        while (!whole(list)) turns.next {
            val n = of(list) + step
            state = list to if (n >= inView) Int.MAX_VALUE else n
        }
    }
}

/** Down, pressed before what's below is there ([ready]), is done once it is, unless another key comes first. */
@Composable
internal fun Modifier.downWaits(ready: () -> Boolean): Modifier {
    val focus = LocalFocusManager.current
    val there by rememberUpdatedState(ready)
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { asked && there() }.collect { go ->
            if (!go) return@collect
            asked = false
            withFrameNanos { }
            focus.moveFocus(FocusDirection.Down)
        }
    }
    return onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
        asked = e.key == Key.DirectionDown && !there()
        asked
    }
}
