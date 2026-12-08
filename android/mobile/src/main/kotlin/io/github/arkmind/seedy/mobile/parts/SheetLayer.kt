package io.github.arkmind.seedy.mobile.parts

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.arkmind.seedy.ui.components.rememberOverlayExit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** The page under a sheet, dimmed (Request seasons' frame). */
val SheetScrim = Color(0xA8050505)

/**
 * How every phone sheet moves, whatever its frame (BottomSheet, TallSheet, the remote's, the sleep timer's…): it slides
 * up as the page dims; drag it down by anything that doesn't scroll, or pull its list down from the top, and it
 * follows the finger, closing when let go far or fast enough; a back swipe shrinks it a little. Back, a tap on the
 * dimmed page or a swipe close it, and it slides away instead of vanishing, also when the page closes it (inside an
 * [io.github.arkmind.seedy.ui.components.Overlay]).
 *
 * [sheet] draws the sheet at the bottom of the screen with the modifier it's handed first in its chain; the room it
 * leaves above itself belongs in a max height, not a padding (a padding would catch taps meant for the dimmed page).
 */
@Composable
fun SheetLayer(onDismiss: () -> Unit, scrim: Color = SheetScrim, sheet: @Composable BoxWithConstraintsScope.(Modifier) -> Unit) {
    val slot = rememberOverlayExit()
    val leaving = slot?.leaving == true
    val dismiss by rememberUpdatedState(onDismiss)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = remember { SheetMotion(scope, density) }
    motion.leaving = leaving
    motion.onDismiss = dismiss
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { motion.open() }
    LaunchedEffect(leaving) {
        if (leaving) {
            focus.clearFocus(force = true)
            motion.close()
            slot.gone()
        }
    }
    PredictiveBackHandler(enabled = !leaving) { events ->
        try {
            events.collect { motion.back = it.progress }
            dismiss()
        } catch (e: CancellationException) {
            motion.unBack()
            throw e
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = motion.shown.coerceIn(0f, 1f) }.background(scrim).tap { if (!motion.leaving) dismiss() })
        sheet(Modifier.align(Alignment.BottomCenter).then(motion.modifier))
        // On its way out, it's past touching (and so is the page, until it's gone).
        if (leaving) Box(Modifier.fillMaxSize().swallowTouches())
    }
}

private fun Modifier.swallowTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

// Material's emphasized deceleration: quick off the mark, a long soft landing.
private val Arrive = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

@Stable
private class SheetMotion(private val scope: CoroutineScope, density: Density) {
    /** 0: below the screen, 1: all the way up. */
    var shown by mutableFloatStateOf(0f)
    /** How far a back swipe has gone, 0–1. */
    var back by mutableFloatStateOf(0f)
    var leaving = false
    var onDismiss: () -> Unit = {}
    private var height = 0f
    private var target = 1f
    private var job: Job? = null
    private val flingSpeed = with(density) { 900.dp.toPx() }
    private val farEnough = with(density) { 140.dp.toPx() }

    fun open() {
        if (shown < 1f) go(1f, 0f, tween(340, easing = Arrive))
    }

    /** Slides it out (or lets a fling that's already taking it out finish). */
    suspend fun close() {
        if (target != 0f || job?.isActive != true) go(0f, 0f, tween(240, easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)))
        job?.join()
    }

    fun unBack() {
        scope.launch { animate(back, 0f, animationSpec = spring(stiffness = 900f)) { v, _ -> back = v } }
    }

    /** Moves it by [dy] px (down is positive); what it took of it. */
    private fun dragBy(dy: Float): Float {
        if (height <= 0f || leaving) return 0f
        job?.cancel()
        val before = shown
        shown = (shown - dy / height).coerceIn(0f, 1f)
        return (before - shown) * height
    }

    /** The finger's off at [velocity] px/s (down is positive): closes it when it went far or fast enough, else back up. */
    private fun release(velocity: Float) {
        if (leaving || height <= 0f) return
        val v = -velocity / height
        val pulled = (1f - shown) * height
        val closing = velocity > flingSpeed || (pulled > minOf(farEnough, height * .35f) && velocity > -flingSpeed)
        if (closing) {
            // The page lets go of it, or it comes back if the page keeps it.
            go(0f, v, spring(dampingRatio = 1f, stiffness = 700f)) { if (!leaving) go(1f, 0f, spring(dampingRatio = 1f, stiffness = 500f)) }
            onDismiss()
        } else if (shown < 1f) {
            go(1f, v, spring(dampingRatio = 1f, stiffness = 500f))
        }
    }

    private fun go(to: Float, velocity: Float, spec: AnimationSpec<Float>, then: (() -> Unit)? = null) {
        job?.cancel()
        target = to
        job = scope.launch {
            animate(shown, to, velocity, spec) { value, _ -> shown = value }
            then?.invoke()
        }
    }

    /** The sheet is following the finger (until it lifts). */
    private var pulling = false
    /** The finger let go of a pull: the list under it mustn't fling. */
    private var swallowFling = false

    private val nested = object : NestedScrollConnection {
        // The list is at its top and the finger keeps going down: the sheet takes over (not a fling's leftovers).
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (pulling || available.y <= 0f || source != NestedScrollSource.UserInput || leaving) return Offset.Zero
            pulling = true
            return Offset(0f, dragBy(available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!pulling && !swallowFling) return Velocity.Zero
            swallowFling = false
            return available
        }
    }

    /*
     * The finger is followed from outside the part that moves. Compose doesn't tell a pointer handler about a move that
     * leaves the finger where it was on it, and a sheet that follows the finger keeps it right there: handlers inside
     * it (a draggable, its list) would miss most of a pull and the sheet would lag half a finger behind.
     */
    private val follow = Modifier.pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            pulling = false
            swallowFling = false
            var travel = Offset.Zero
            while (true) {
                // Before anything in the sheet: while it's being pulled, the move is the sheet's alone.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                tracker.addPosition(change.uptimeMillis, change.position)
                if (change.changedToUpIgnoreConsumed()) {
                    if (pulling) {
                        pulling = false
                        swallowFling = true
                        release(tracker.calculateVelocity().y)
                        change.consume()
                    }
                    break
                }
                if (pulling) {
                    dragBy(change.positionChangeIgnoreConsumed().y)
                    change.consume()
                    continue
                }
                // After it: a list, a row or a slider that took the move keeps it (a list at its top hands over above).
                awaitPointerEvent(PointerEventPass.Main)
                if (pulling || change.isConsumed || leaving) {
                    if (pulling) change.consume()
                    continue
                }
                travel += change.positionChangeIgnoreConsumed()
                if (abs(travel.y) > slop && abs(travel.y) > abs(travel.x)) {
                    pulling = true
                    dragBy(travel.y - sign(travel.y) * slop)
                    change.consume()
                }
            }
        }
    }

    // Placed lower rather than drawn lower, so it takes taps where it's seen.
    val modifier: Modifier = follow
        .nestedScroll(nested)
        .layout { measurable, constraints ->
            val p = measurable.measure(constraints)
            height = p.height.toFloat()
            layout(p.width, p.height) { p.place(0, ((1f - shown).coerceAtLeast(0f) * p.height).roundToInt()) }
        }
        .graphicsLayer {
            val s = 1f - .05f * back
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(.5f, 1f)
        }
}
