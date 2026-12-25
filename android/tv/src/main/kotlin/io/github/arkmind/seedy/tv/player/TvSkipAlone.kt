package io.github.arkmind.seedy.tv.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import java.util.UUID

/** How long Skip stays up by itself: time to pick up the remote. */
internal const val SkipAloneMs = 8_000L

/** Whether Skip is [up] by itself; [putAway] takes it down for good. */
internal class SkipAlone(val up: Boolean, val putAway: () -> Unit)

/**
 * Skip intro, recap or credits without the controls: it comes up when there's something to [skip] and nothing else is
 * on screen ([free]), for [SkipAloneMs] of playing. Once each time: when that's over, or something else came up, it's
 * only with the controls.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun rememberSkipAlone(skip: UUID?, playing: Boolean, free: Boolean): SkipAlone {
    // A new one each time there's something else to skip, so an earlier one's end doesn't count for it.
    var seen by remember(skip) { mutableStateOf(false) }
    val up = skip != null && free && !seen
    val plays by rememberUpdatedState(playing)
    LaunchedEffect(skip, up) {
        if (!up) return@LaunchedEffect
        try {
            // Paused, it waits, and has its whole time again after.
            snapshotFlow { plays }.transformLatest { if (it) { delay(SkipAloneMs); emit(Unit) } }.first()
        } finally {
            seen = true
        }
    }
    return SkipAlone(up) { seen = true }
}
