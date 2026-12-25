package io.github.arkmind.seedy.player

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import io.github.peerless2012.ass.Ass
import io.github.peerless2012.ass.AssRender
import io.github.peerless2012.ass.AssTexType
import io.github.peerless2012.ass.AssTrack
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * libass drawing a [StyledScript], frame by frame: fonts, karaoke, signs, drawings and effects as the file has them.
 * It runs on a thread of its own, one call at a time; [close] frees it once the call under way is done.
 */
class StyledSubtitles private constructor(
    private val thread: java.util.concurrent.ExecutorService,
    private val ass: Ass,
    private val dialogue: Part?,
    private val rest: Part?,
    /** The video's frames a second (0: unknown); a subtitle has nothing new to show in between ([videoFrameMs]). */
    val frameRate: Float,
) {
    private val parts = listOfNotNull(dialogue, rest)
    private val dispatcher = thread.asCoroutineDispatcher()
    @Volatile private var closed = false
    private var size = IntArray(4)

    private class Part(val track: AssTrack, val render: AssRender) {
        var pieces: List<Piece> = emptyList()
    }

    /** One of libass's images: a coverage mask drawn in [color] (ARGB) at [x], [y] of the frame. */
    class Piece(val mask: Bitmap, val x: Int, val y: Int, val color: Int)

    /** A drawn frame, [width] × [height]: the dialogue that can rise over the controls, and the rest. */
    class Frame(val width: Int, val height: Int, val dialogue: List<Piece>, val rest: List<Piece>) {
        /** The dialogue's lowest edge in the frame (0 without dialogue). */
        val dialogueBottom: Int = dialogue.maxOfOrNull { it.y + it.mask.height } ?: 0
    }

    /**
     * The subtitles at [timeMs], [width] × [height] over a [videoWidth] × [videoHeight] video; null when nothing changed
     * since the last frame.
     */
    suspend fun render(timeMs: Long, width: Int, height: Int, videoWidth: Int, videoHeight: Int): Frame? = withContext(dispatcher) {
        if (closed || width <= 0 || height <= 0) return@withContext null
        var changed = false
        if (size[0] != width || size[1] != height || size[2] != videoWidth || size[3] != videoHeight) {
            size = intArrayOf(width, height, videoWidth, videoHeight)
            for (p in parts) {
                p.render.setFrameSize(width, height)
                if (videoWidth > 0 && videoHeight > 0) p.render.setStorageSize(videoWidth, videoHeight)
            }
            changed = true
        }
        for (p in parts) {
            val f = p.render.renderFrame(timeMs, AssTexType.BITMAP_ALPHA)
            if (f == null) {
                // Nothing on screen for this part.
                if (p.pieces.isNotEmpty() || changed) {
                    p.pieces = emptyList()
                    changed = true
                }
            } else if (f.changed != 0 || changed) {
                p.pieces = f.images.orEmpty().mapNotNull { tex -> tex.bitmap?.let { Piece(it, tex.x, tex.y, argb(tex.color)) } }
                changed = true
            }
        }
        if (changed) Frame(width, height, dialogue?.pieces.orEmpty(), rest?.pieces.orEmpty()) else null
    }

    /** Stops drawing at once; libass is freed on its thread after the frame under way. Twice is fine. */
    fun close() {
        if (closed) return
        closed = true
        thread.execute {
            for (p in parts) {
                p.render.release()
                p.track.release()
            }
            ass.release()
        }
        thread.shutdown()
    }

    companion object {
        /** libass set up with [script]'s fonts and its parts (fonts and scripts load on libass's thread), over a video of [frameRate]. */
        suspend fun open(script: StyledScript, frameRate: Float = 0f): StyledSubtitles {
            val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "seedy-libass").apply { isDaemon = true } }
            return try {
                withContext(thread.asCoroutineDispatcher()) {
                    val ass = Ass()
                    for (f in script.fonts) ass.addFont(f.name, f.data)
                    fun part(bytes: ByteArray): Part {
                        val track = ass.createTrack()
                        track.readBuffer(bytes)
                        val render = ass.createRender()
                        render.setTrack(track)
                        // Each part has its own caches: 32 MB of drawn glyphs apiece keeps a TV box comfortable.
                        render.setCacheLimit(0, 32)
                        return Part(track, render)
                    }
                    StyledSubtitles(thread, ass, script.dialogue?.let(::part), script.rest?.let(::part), frameRate)
                }
            } catch (e: Throwable) {
                thread.shutdown()
                throw e
            }
        }

        /** libass's RRGGBBAA, where AA is transparency, as ARGB. */
        private fun argb(color: Int): Int = ((255 - (color and 0xFF)) shl 24) or (color ushr 8)
    }
}

/**
 * [subs] drawn over the picture: where [player]'s video sits in this box, as the video frame places it ([scale]; with
 * [bars], the frame enlarged so the bars leave the screen, see [BlackBars.crop]), [offsetMs] later than the file says.
 * Dialogue placed by its margins keeps [clear] above the box's bottom edge (the player's controls), and stays on screen
 * when the picture is cropped; the rest (signs, karaoke) stays where the file puts it.
 */
@Composable
fun StyledSubtitlesOverlay(
    subs: StyledSubtitles,
    player: Player,
    offsetMs: Long,
    clear: Dp,
    bars: Bars? = null,
    scale: ContentScale = ContentScale.Fit,
) {
    var video by remember(player) { mutableStateOf(player.videoSize) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                video = videoSize
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    var shown by remember(subs) { mutableStateOf<StyledSubtitles.Frame?>(null) }
    val clearPx by animateFloatAsState(with(LocalDensity.current) { clear.toPx() }, tween(300), label = "clear")
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val v = video
        val vw = v.width * (if (v.pixelWidthHeightRatio > 0f) v.pixelWidthHeightRatio else 1f)
        val vh = v.height.toFloat()
        if (vw <= 0f || vh <= 0f) return@BoxWithConstraints
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val picture = pictureRect(vw, vh, boxW, boxH, bars, scale)
        // libass draws at the picture's size, at most 1080 lines tall (a 4K screen scales that up).
        val down = max(1f, picture.height() / 1080f)
        val w = (picture.width() / down).roundToInt()
        val h = (picture.height() / down).roundToInt()
        val storageW = vw.roundToInt()
        LaunchedEffect(subs, w, h, storageW, v.height, offsetMs) {
            var last = Long.MIN_VALUE
            var frameAt = 0L
            var vsync = 16_666_667L
            var took = 0L
            while (isActive) {
                if (!player.isPlaying) {
                    // Paused: draw the position itself, and look again now and then (seeks, track changes).
                    frameAt = 0L
                    val t = player.currentPosition - offsetMs
                    if (t != last) {
                        last = t
                        subs.render(t, w, h, storageW, v.height)?.let { shown = it }
                    }
                    delay(50)
                    continue
                }
                val now = withFrameNanos { it }
                if (frameAt != 0L) vsync = (vsync * 7 + (now - frameAt).coerceIn(4_000_000L, 50_000_000L)) / 8
                frameAt = now
                // What libass draws now reaches the screen a few refreshes later (the drawing, then Compose's frame and
                // the display's), while the video shows each picture on time: draw where the video will be by then.
                val ahead = ((took + vsync - 1) / vsync + 2) * vsync / 1_000_000L
                // (At the start of that video frame: until the next one there's nothing to draw again.)
                val t = videoFrameMs(player.currentPosition + (ahead * player.playbackParameters.speed).toLong(), subs.frameRate) - offsetMs
                if (t == last) continue
                last = t
                val start = System.nanoTime()
                subs.render(t, w, h, storageW, v.height)?.let { shown = it }
                took = (took * 3 + (System.nanoTime() - start)) / 4
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val f = shown ?: return@Canvas
            val k = picture.width() / f.width
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                nc.save()
                nc.translate(picture.left, picture.top)
                nc.scale(k, picture.height() / f.height)
                for (p in f.rest) draw(nc, p, paint)
                if (f.dialogue.isNotEmpty()) {
                    val bottom = picture.top + f.dialogueBottom * picture.height() / f.height
                    val lift = max(0f, bottom - (size.height - clearPx))
                    nc.translate(0f, -lift * f.height / picture.height())
                    for (p in f.dialogue) draw(nc, p, paint)
                }
                nc.restore()
            }
        }
    }
}

private fun draw(canvas: android.graphics.Canvas, p: StyledSubtitles.Piece, paint: Paint) {
    // An alpha-only bitmap draws in the paint's colour.
    paint.color = p.color
    canvas.drawBitmap(p.mask, p.x.toFloat(), p.y.toFloat(), paint)
}

/** When the video frame on screen at [ms] came up, at [frameRate] frames a second (0: unknown, [ms] itself). */
internal fun videoFrameMs(ms: Long, frameRate: Float): Long {
    if (frameRate <= 0f || ms < 0) return ms
    // Files round their frames' times to the millisecond: one that starts at 83.4 is there from 83.
    val frame = floor((ms + 1) * frameRate.toDouble() / 1000)
    return (frame * 1000 / frameRate).roundToLong()
}

/** Where a [vw] × [vh] picture sits in a [boxW] × [boxH] box, as the player's video frame places it. */
internal fun pictureRect(vw: Float, vh: Float, boxW: Float, boxH: Float, bars: Bars?, scale: ContentScale): RectF {
    val frame = bars?.let { BlackBars.crop(it, vw, vh, boxW, boxH) }
    val box = if (frame != null) RectF(frame.left, frame.top, frame.left + frame.width, frame.top + frame.height) else RectF(0f, 0f, boxW, boxH)
    val f = scale.computeScaleFactor(Size(vw, vh), Size(box.width(), box.height()))
    val w = vw * f.scaleX
    val h = vh * f.scaleY
    return RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2)
}
