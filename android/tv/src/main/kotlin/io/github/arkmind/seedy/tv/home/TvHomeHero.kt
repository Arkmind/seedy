package io.github.arkmind.seedy.tv.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.arkmind.seedy.core.format.cardTitle
import io.github.arkmind.seedy.core.format.episodeShort
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.progress
import io.github.arkmind.seedy.core.format.rating
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.format.year
import io.github.arkmind.seedy.core.format.yearRange
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.rememberSettled
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** What the hero shows: a title and why it's there (the focused card's row, or Seedy's featured reason). */
internal data class HeroPick(val item: BaseItemDto, val reason: String)

/** How wide Home asks for a title's backdrop; its page shows that one until its own, larger, is in. */
internal const val TvBackdropWidth = 1480

/**
 * The focused title's backdrop at the top right, faded into the page on its left and bottom. It follows the remote once
 * it rests on a card: the pictures passed on the way aren't loaded (each is as heavy as a dozen cards).
 */
@Composable
internal fun Backdrop(item: () -> BaseItemDto?) {
    val viewer = LocalViewer.current
    val context = LocalContext.current
    val shown by rememberSettled(quiet = 250, always = true, value = item)
    val url = shown?.takeIf { viewer.backdrops }?.let { viewer.images?.backdrop(it, TvBackdropWidth) }
    // From the oldest to the newest: a picture fades in over the others once it's loaded, and they go when it covers them.
    val pictures = remember { mutableStateListOf<Picture>() }
    LaunchedEffect(url) {
        // One still loading when the remote moved on isn't wanted any more.
        pictures.removeAll { !it.loaded }
        if (pictures.lastOrNull()?.url != url && (url != null || pictures.isNotEmpty())) pictures += Picture(url)
    }
    if (pictures.isEmpty()) return
    Box(
        Modifier.fillMaxWidth().wrapContentWidth(Alignment.End).size(1480.bp, 760.bp).graphicsLayer {
            // At rest the picture and its shades are kept drawn, as one: the rows gliding over them cost a TV's small
            // graphics chip one picture a frame instead of three layers. While one fades in, they're drawn as they come.
            compositingStrategy = if (pictures.none { it.loaded && !it.shown }) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }.drawWithCache {
            // Only over the picture: anywhere else it's the page's colour on itself.
            val left = 1920.bp.toPx() - size.width
            val side = Brush.horizontalGradient(
                0f to SeedyColors.Bg, 0.34f to SeedyColors.Bg, 0.6f to SeedyColors.Bg.copy(alpha = 0.7f), 1f to Color.Transparent,
                startX = -left, endX = 1300.bp.toPx() - left,
            )
            val top = 400.bp.toPx()
            val foot = Brush.verticalGradient(listOf(Color.Transparent, SeedyColors.Bg), startY = top, endY = size.height)
            onDrawWithContent {
                drawContent()
                drawRect(side, size = Size(1300.bp.toPx() - left, size.height))
                drawRect(foot, Offset(0f, top), Size(size.width, size.height - top))
            }
        },
    ) {
        pictures.forEach { picture ->
            key(picture) {
                val shade = remember { Animatable(0f) }
                LaunchedEffect(picture.loaded) {
                    if (!picture.loaded) return@LaunchedEffect
                    shade.animateTo(1f, tween(300))
                    picture.shown = true
                    pictures.removeRange(0, pictures.indexOf(picture).coerceAtLeast(0))
                }
                // The picture itself is drawn see-through: no copy of the page to blend, as an ordinary fade makes.
                val fade = Modifier.fillMaxSize().graphicsLayer { alpha = shade.value; compositingStrategy = CompositingStrategy.ModulateAlpha }
                if (picture.blank) Box(fade.background(SeedyColors.Bg))
                else AsyncImage(remember { ImageRequest.Builder(context).data(picture.url).crossfade(false).build() }, null, fade, contentScale = ContentScale.Crop, onSuccess = { picture.loaded = true }, onError = { picture.blank = true; picture.loaded = true })
            }
        }
    }
}

/** A backdrop on its way in, or in place ([shown]); [blank]: none (or it can't be had), the page's colour covers the one before. */
private class Picture(val url: String?) {
    var blank by mutableStateOf(url == null)
    var loaded by mutableStateOf(url == null)
    var shown by mutableStateOf(false)
}

/** More than the hero's two lines of overview ever take: Android measures the whole text it's given, however long. */
private const val OverviewLetters = 260

/**
 * The hero always takes 272 px, so the rows under it stay put. A title on two lines runs on into the gap above the
 * rows (up to 304 px), and past that the overview gives up lines: the time left is never the one cut.
 *
 * It changes once the remote rests on a card, as the row comes to a stop: five texts to lay out, one with letters 80 px
 * tall, is more than a frame's work on a TV, which showed when it fell in the middle of the movement.
 */
@Composable
internal fun Hero(hero: () -> HeroPick?, loading: Boolean) {
    val pick = rememberSettled(quiet = 150, always = true, value = hero).value
    // Its own layer: what moves elsewhere on the page doesn't draw its texts again.
    Column(Modifier.graphicsLayer {}.width(900.bp).height(272.bp).wrapContentHeight(Alignment.Top, unbounded = true).heightIn(max = 304.bp), verticalArrangement = Arrangement.spacedBy(14.bp)) {
        if (pick == null) {
            // Also on the frame between the title's arrival and its place here.
            if (loading || hero() != null) {
                Block(200.bp, 18.bp)
                Block(620.bp, 68.bp)
                Block(280.bp, 22.bp)
                Block(820.bp, 22.bp)
                Block(560.bp, 22.bp)
            }
            return@Column
        }
        val item = pick.item
        val accent = LocalAccent.current
        if (pick.reason.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.bp)) {
                Box(Modifier.size(8.bp).background(accent, CircleShape))
                SText(t(pick.reason), size = 18.bsp, weight = 800, tracking = 0.1f, color = accent, uppercase = true, maxLines = 1)
            }
        }
        val title = item.cardTitle
        SText(title, size = heroSize(title), weight = 900, lineHeight = 0.9f, tracking = -0.02f, color = SeedyColors.White, uppercase = true, maxLines = 2)
        val lead = if (item.type == BaseItemKind.EPISODE) join(item.episodeShort, item.name) else item.yearRange
        val rest = join(if (item.type == BaseItemKind.EPISODE) item.year else null, item.rating, item.genres?.firstOrNull())
        BasicText(
            buildAnnotatedString {
                append(lead)
                if (rest.isNotEmpty()) withStyle(SpanStyle(color = SeedyColors.Text2, fontWeight = FontWeight(500))) { append(if (lead.isEmpty()) rest else " · $rest") }
            },
            style = BaseText.copy(fontSize = 22.bsp, fontWeight = FontWeight(600), color = SeedyColors.Text),
            maxLines = 1,
        )
        item.overview?.takeIf { it.isNotBlank() }?.let {
            SText(it.take(OverviewLetters), Modifier.width(820.bp).weight(1f, fill = false), size = 22.bsp, lineHeight = 1.5f, color = SeedyColors.TextHero, maxLines = 2)
        }
        val progress = item.progress
        if (item.inProgress) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
                Box(Modifier.size(300.bp, 6.bp).clip(RoundedCornerShape(3.bp)).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(SeedyColors.White))
                }
                SText(timeLeft(item.remainingSeconds), size = 18.bsp, color = SeedyColors.Text2)
            }
        }
    }
}

/**
 * 80 px, or smaller (down to 52 px) so the title fits the hero's 900 px on one line where it can: two lines
 * cost the hero its spare room. Noto Sans Black capitals run about 0.72 em.
 */
private fun heroSize(title: String): TextUnit {
    val fit = 900f / (title.length.coerceAtLeast(4) * 0.72f)
    // In steps of 4 px: letters already drawn at a size are used again, where a size per title draws them all anew.
    return ((fit.coerceIn(52f, 80f) / 4f).toInt() * 4 / 2f).sp
}
