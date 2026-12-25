package io.github.arkmind.seedy.tv.parts

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.abs
import kotlin.math.exp

/**
 * Scrolls a list of rows to the one in use. Unlike `animateScrollToItem`:
 * - another press while it moves only changes where it's going: it keeps its speed, instead of stopping and starting
 *   again on every row passed;
 * - it follows the row where it really is: rows change height on the way (the card in use grows, the one left shrinks),
 *   which made the list go too far, then jump back once it had stopped.
 */
internal class RowGlide(private val list: LazyListState) {
    private var target = 0
    private var gliding = false

    /** Returns once there, or at once while an earlier call is still moving: that one goes on to [index]. */
    suspend fun to(index: Int) {
        target = index
        if (gliding) return
        val pace = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
        // Animations are off in Android's settings.
        if (pace == 0f) return list.scrollToItem(index)
        gliding = true
        try {
            list.scroll {
                // How far the row is from its place, and how fast that changes (px, px/s): a spring without bounce.
                var away = 0f
                var speed = 0f
                var last = 0L
                while (true) {
                    val seconds = withFrameNanos { now ->
                        // The first frame moves already; after a late one, the list doesn't leap.
                        (if (last == 0L) Frame else ((now - last) / 1e9f).coerceAtMost(Frame * 3)).also { last = now }
                    } / pace
                    val at = offsetOf(target) ?: break
                    if (abs(at - away) > 1f) away = at
                    val pull = speed + Stiffness * away
                    val fade = exp(-Stiffness * seconds)
                    away = (away + pull * seconds) * fade
                    speed = (speed - Stiffness * pull * seconds) * fade
                    val there = abs(away) < 0.5f && abs(speed) < 30f
                    val asked = at - (if (there) 0f else away)
                    val moved = scrollBy(asked)
                    // There, or at the list's end.
                    if (there || abs(moved) < abs(asked) - 1f) break
                }
            }
        } finally {
            gliding = false
        }
    }

    /** Where a row starts, from the list's top; worked out from the rows in view for one further away. */
    private fun offsetOf(index: Int): Float? {
        val rows = list.layoutInfo.visibleItemsInfo
        val first = rows.firstOrNull() ?: return null
        rows.firstOrNull { it.index == index }?.let { return it.offset.toFloat() }
        val last = rows.last()
        // From row to row, the gap between them too; with a single one in view, its height.
        val each = if (rows.size > 1) (last.offset - first.offset) / (rows.size - 1f) else first.size.toFloat()
        return if (index > last.index) last.offset + (index - last.index) * each else first.offset - (first.index - index) * each
    }

    private companion object {
        const val Frame = 1 / 60f
        /** Per second: about a third of a second from row to row. */
        const val Stiffness = 20f
    }
}

@Composable
internal fun rememberRowGlide(list: LazyListState): RowGlide = remember(list) { RowGlide(list) }
