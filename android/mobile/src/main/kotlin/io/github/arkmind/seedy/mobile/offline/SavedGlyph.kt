package io.github.arkmind.seedy.mobile.offline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.SeedyColors

/**
 * Where a title stands on this phone, for the details page's Download button and episode rows: [state] null when it
 * isn't saved; [fraction] how far it downloaded; [meta] the episode row's line instead of its usual one.
 */
data class SavedState(val state: OfflineState?, val fraction: Float = 0f, val meta: String? = null)

/** The boards' glyph for [s]: an arrow, a ring filling up, the light disc with a check, or a cloud struck through ([away]). */
@Composable
fun SavedGlyph(s: SavedState, away: Boolean = false, size: Dp = 22.dp) {
    when {
        away && s.state != OfflineState.Done -> SIcon(OfflineIcons.CloudOff, size = 21.dp, color = SeedyColors.Text2, stroke = 2.2f)
        s.state == null -> SIcon(WebIcons.Download, size = 21.dp, color = SeedyColors.Text2, stroke = 2.1f)
        s.state == OfflineState.Done -> DoneDisc(size)
        s.state == OfflineState.Failed -> SIcon(WebIcons.Warn, size = 21.dp, color = SeedyColors.Danger, stroke = 2.2f)
        else -> Ring(if (s.state == OfflineState.Downloading) s.fraction else 0f, paused = s.state == OfflineState.Paused)
    }
}

/** On this phone: a light disc with a dark check. */
@Composable
fun DoneDisc(size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        drawCircle(SeedyColors.Inverse, 10f * u, Offset(12f * u, 12f * u))
        val p = Path().apply {
            moveTo(7.5f * u, 12.5f * u)
            lineTo(10.5f * u, 15.5f * u)
            lineTo(16.5f * u, 9f * u)
        }
        drawPath(p, SeedyColors.InkInverse, style = Stroke(2.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Downloading: a ring filling up around a stop square (a play triangle while paused). */
@Composable
fun Ring(fraction: Float, paused: Boolean = false, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val r = 9f * u
        val topLeft = Offset(12f * u - r, 12f * u - r)
        drawCircle(Color(0xFF3A3A3A), r, Offset(12f * u, 12f * u), style = Stroke(2.5f * u))
        if (fraction > 0f) {
            drawArc(Color.White, -90f, 360f * fraction.coerceIn(0f, 1f), false, topLeft, Size(2 * r, 2 * r), style = Stroke(2.5f * u, cap = StrokeCap.Round))
        }
        if (paused) {
            val p = Path().apply {
                moveTo(10f * u, 8.8f * u)
                lineTo(15.4f * u, 12f * u)
                lineTo(10f * u, 15.2f * u)
                close()
            }
            drawPath(p, Color.White)
        } else {
            drawRoundRect(Color.White, Offset(9.5f * u, 9.5f * u), Size(5f * u, 5f * u), CornerRadius(1f * u))
        }
    }
}
