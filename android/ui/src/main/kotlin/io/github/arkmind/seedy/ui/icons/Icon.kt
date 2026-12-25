package io.github.arkmind.seedy.ui.icons

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlin.math.roundToInt

/** One shape of an icon: SVG path data on a 24 px grid, outlined, and filled when [filled]. */
data class IconPart(val d: String, val filled: Boolean = false)

/** An icon as the boards draw it: shapes on a 24 px grid with round caps; [stroke] is the line width (0: solid). */
data class IconDef(val stroke: Float, val parts: List<IconPart>) {
    constructor(stroke: Float, vararg paths: String) : this(stroke, paths.map { IconPart(it) })

    /** The shapes, read from their path data once for the whole app. */
    private val shapes by lazy { parts.map { PathParser().parsePathString(it.d).toPath() } }

    /** The icon as last drawn, by size in pixels and line width: a menu that opens shows it again, without drawing it. */
    private val drawn = HashMap<Pair<Int, Float>, ImageBitmap>(2)

    /** The icon's shape [px] wide and high, for a tint to colour. */
    internal fun image(px: Int, stroke: Float): ImageBitmap = synchronized(drawn) {
        drawn[px to stroke] ?: draw(px, stroke).also {
            // An icon has a size or two; more means its size is changing.
            if (drawn.size >= 6) drawn.clear()
            drawn[px to stroke] = it
        }
    }

    private fun draw(px: Int, stroke: Float): ImageBitmap {
        val image = ImageBitmap(px, px, ImageBitmapConfig.Alpha8)
        val canvas = Canvas(image)
        canvas.scale(px / 24f, px / 24f)
        val fill = Paint()
        val line = Paint().apply {
            style = PaintingStyle.Stroke
            strokeWidth = stroke
            strokeCap = StrokeCap.Round
            strokeJoin = StrokeJoin.Round
        }
        shapes.forEachIndexed { i, shape ->
            if (parts[i].filled) canvas.drawPath(shape, fill)
            if (stroke > 0f) canvas.drawPath(shape, line)
        }
        image.prepareToDraw()
        return image
    }
}

/** Draws [icon] at [size] in [color]. [stroke] overrides the line width where a board draws it thicker or thinner. */
@Composable
fun SIcon(icon: IconDef, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = SeedyColors.Text, stroke: Float = icon.stroke) {
    Spacer(
        modifier.size(size).drawWithCache {
            val room = this.size
            val px = room.minDimension.roundToInt()
            if (px < 1) return@drawWithCache onDrawBehind {}
            val image = icon.image(px, stroke)
            val at = Offset(((room.width - px) / 2).roundToInt().toFloat(), ((room.height - px) / 2).roundToInt().toFloat())
            val tint = ColorFilter.tint(color)
            onDrawBehind { drawImage(image, at, colorFilter = tint) }
        },
    )
}

/** Icons only the Android boards draw (the web set is in [WebIcons]). */
object AppIcons {
    val Libraries = IconDef(
        2f,
        "M5.5 4h3.5a1.5 1.5 0 0 1 1.5 1.5v3.5a1.5 1.5 0 0 1-1.5 1.5h-3.5a1.5 1.5 0 0 1-1.5-1.5v-3.5a1.5 1.5 0 0 1 1.5-1.5Z",
        "M15 4h3.5a1.5 1.5 0 0 1 1.5 1.5v3.5a1.5 1.5 0 0 1-1.5 1.5h-3.5a1.5 1.5 0 0 1-1.5-1.5v-3.5a1.5 1.5 0 0 1 1.5-1.5Z",
        "M5.5 13.5h3.5a1.5 1.5 0 0 1 1.5 1.5v3.5a1.5 1.5 0 0 1-1.5 1.5h-3.5a1.5 1.5 0 0 1-1.5-1.5v-3.5a1.5 1.5 0 0 1 1.5-1.5Z",
        "M15 13.5h3.5a1.5 1.5 0 0 1 1.5 1.5v3.5a1.5 1.5 0 0 1-1.5 1.5h-3.5a1.5 1.5 0 0 1-1.5-1.5v-3.5a1.5 1.5 0 0 1 1.5-1.5Z",
    )
    val Requests = IconDef(2f, "M12 3v10", "M8 9l4 4 4-4", "M4 14v4a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-4")
    val Movies = IconDef(
        2f,
        "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M7 4v16M17 4v16", "M3 9h4M3 15h4M17 9h4M17 15h4",
    )
    val Shows = IconDef(2f, "M5 6h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z", "M8 2.5l4 3.5 4-3.5")
    val LiveTv = IconDef(2f, "M12 12v9", "M8.5 8.5a5 5 0 0 1 7 0", "M5.6 5.6a9 9 0 0 1 12.8 0")
    val RailSearch = IconDef(2f, "M11 4a7 7 0 1 1 0 14a7 7 0 1 1 0-14z", "M20 20l-4-4")
    val Backspace = IconDef(2f, "M9 5h11a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H9l-6-7z", "M12 9.5l5 5M17 9.5l-5 5")
    val SpaceBar = IconDef(2f, "M4 10v5h16v-5")
    val Phone = IconDef(2f, "M9.5 2.5h5a2.5 2.5 0 0 1 2.5 2.5v14a2.5 2.5 0 0 1-2.5 2.5h-5a2.5 2.5 0 0 1-2.5-2.5v-14a2.5 2.5 0 0 1 2.5-2.5Z", "M11 18h2")
    val ShowPassword = IconDef(2f, "M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z")
    val Server = IconDef(
        2f,
        "M5 4h14a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z",
        "M5 13h14a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2Z", "M7 7.5h.01", "M7 16.5h.01",
    )
    /** A solid heart (a favourite channel). */
    val HeartSolid = IconDef(0f, listOf(IconPart("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z", filled = true)))
    /** The players' Subtitles and audio. */
    val Tracks = IconDef(2f, "M6 5h12a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3z", "M7 11h3M13 11h4", "M7 15h6M15.5 15H17")
    /** The players' Episodes (a stack of screens). */
    val PlayerEpisodes = IconDef(2f, "M5 8h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z", "M6 5h12", "M9 2h6")
    val Speed = IconDef(2f, "M12 21a9 9 0 1 1 9-9", "M12 12l4-4")
    /** The server finder's: two stacked boxes. */
    val ServerStack = IconDef(2.2f, "M4 4h16v6H4z", "M4 14h16v6H4z", "M8 7h.01", "M8 17h.01")
    val Mic = IconDef(2f, "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3Z", "M5 11a7 7 0 0 0 14 0", "M12 18v3")
    val MoreVertical = IconDef(
        0f,
        listOf(
            IconPart("M10.2 5a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0 -3.6 0Z", filled = true),
            IconPart("M10.2 12a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0 -3.6 0Z", filled = true),
            IconPart("M10.2 19a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0 -3.6 0Z", filled = true),
        ),
    )
    val History = IconDef(2f, "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0Z", "M12 7.5V12l3 2")
    val Reorder = IconDef(2f, "M4 7h16", "M4 12h16", "M4 17h10")
    val ChannelNumber = IconDef(2f, "M5 9h14", "M5 15h14", "M10 4L8 20", "M16 4l-2 16")

    /* Libraries board: the tiles' kinds. */
    val Layers = IconDef(2.2f, "M12 3l9 5-9 5-9-5z", "M3 13l9 5 9-5")
    val Camera = IconDef(
        2.2f, "M4 7h3l2-3h6l2 3h3a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1z", "M12 10a3.5 3.5 0 1 1 0 7a3.5 3.5 0 1 1 0-7z",
    )
    val Playlist = IconDef(2.2f, "M9 6h11M9 12h11M9 18h11", "M4 6h.01M4 12h.01M4 18h.01")

    /** Series details: an episode row's play button (an outline). */
    val PlayOutline = IconDef(2.2f, "M8 5v14l11-7z")

    /** TV series details: the Episodes button. */
    val Episodes = IconDef(2.2f, "M3 9h18v11H3z", "M6 6h12", "M9 3h6")

    /** A favourite: the heart, filled. */
    val HeartFilled = IconDef(2f, listOf(IconPart("M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z", filled = true)))

    /** On the watchlist: the bookmark, filled. */
    val BookmarkFilled = IconDef(2f, listOf(IconPart("M7 3h10a1 1 0 0 1 1 1v17l-6-4-6 4V4a1 1 0 0 1 1-1z", filled = true)))

    /** The phone boards' row chevron (a little shorter than the web's). */
    val Chevron = IconDef(2.4f, "M9 6l6 6-6 6")

    /** Request seasons: the "approval first" note's clock hands. */
    val ClockHands = IconDef(3f, "M12 7v5l3 2")
}
