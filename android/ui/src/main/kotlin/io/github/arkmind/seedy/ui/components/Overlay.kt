package io.github.arkmind.seedy.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Where a page puts its sheets and dialogs so they cover the app's own chrome too (the phone's tab bar, the TV's
 * rail), as on the boards. The shell draws [content] over everything.
 *
 * The newest overlay is drawn; one that animates its own way out ([rememberOverlayExit]: the phone's sheets) stays
 * drawn after the page lets go of it, until it says it's [OverlaySlot.gone].
 */
class OverlayHost {
    private val slots = mutableStateListOf<OverlaySlot>()
    private val draw: @Composable () -> Unit = { Draw() }

    /** What to draw over the page, null when there's nothing. */
    val content: (@Composable () -> Unit)?
        get() = if (slots.isEmpty()) null else draw

    @Composable
    private fun Draw() {
        val top = slots.lastOrNull { !it.leaving }
        for (slot in slots.toList()) {
            if (slot.leaving || slot === top) {
                key(slot) { CompositionLocalProvider(LocalOverlaySlot provides slot) { slot.content.value() } }
            }
        }
    }

    internal fun add(slot: OverlaySlot) {
        slot.host = this
        slots += slot
    }

    internal fun release(slot: OverlaySlot) {
        if (slot.exits && slot in slots) slot.leaving = true else slots.remove(slot)
    }

    internal fun remove(slot: OverlaySlot) {
        slots.remove(slot)
    }
}

/** One [Overlay] in its host. */
@Stable
class OverlaySlot internal constructor(internal val content: State<@Composable () -> Unit>) {
    internal var host: OverlayHost? = null
    internal var exits = false

    /** The page let go of it: it's on its way out, drawn until [gone]. */
    var leaving by mutableStateOf(false)
        internal set

    /** Its way out is over: the host stops drawing it. */
    fun gone() {
        host?.remove(this)
    }
}

val LocalOverlayHost = staticCompositionLocalOf<OverlayHost?> { null }

private val LocalOverlaySlot = staticCompositionLocalOf<OverlaySlot?> { null }

/**
 * Says the overlay this is drawn in animates its own way out: the host keeps drawing it once the page lets go, with
 * [OverlaySlot.leaving] set, until [OverlaySlot.gone]. Null when it's drawn in place (no host).
 */
@Composable
fun rememberOverlayExit(): OverlaySlot? {
    val slot = LocalOverlaySlot.current
    remember(slot) { slot?.exits = true }
    return slot
}

/** Shows [content] over the whole screen while this is in the composition; in place when there's no host. */
@Composable
fun Overlay(content: @Composable () -> Unit) {
    val host = LocalOverlayHost.current
    if (host == null) {
        content()
        return
    }
    val latest = rememberUpdatedState(content)
    DisposableEffect(host) {
        val slot = OverlaySlot(latest)
        host.add(slot)
        onDispose { host.release(slot) }
    }
}
