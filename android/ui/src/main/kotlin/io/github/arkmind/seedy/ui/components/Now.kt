package io.github.arkmind.seedy.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import java.time.LocalDateTime

/** The time of day, moved on while it's shown: for what airs live, which goes on while the video is paused. */
@Composable
fun rememberNow(): LocalDateTime {
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            delay(10_000)
            value = LocalDateTime.now()
        }
    }
    return now
}
