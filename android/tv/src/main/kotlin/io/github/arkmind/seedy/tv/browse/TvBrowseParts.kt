package io.github.arkmind.seedy.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.libraryMetaLong
import io.github.arkmind.seedy.core.format.progress
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusScale
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.ArtTitle
import io.github.arkmind.seedy.ui.components.CardArtwork
import io.github.arkmind.seedy.ui.components.CardProgress
import io.github.arkmind.seedy.ui.components.WatchedMark
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import kotlin.math.roundToInt

/* Pieces the TV's browse pages share (a library, Favorites, Search, Details). Sizes are the boards' px (.bp). */

/**
 * Board "Android TV · Movies library" card: 16:9 art with the title on it, the white ring when focused, title and
 * line. Held OK opens the title's short menu.
 */
@Composable
fun TvGridCard(
    item: BaseItemDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    meta: String = item.libraryMetaLong,
    onFocus: () -> Unit = {},
) {
    TvPressable(onClick, modifier.onFocusChanged { if (it.isFocused) onFocus() }.tvQuickHold(item)) { focused ->
        Column(verticalArrangement = Arrangement.spacedBy(12.bp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).focusRing(focused, radius = 16.bp, gap = 4.bp, ring = 5.bp).clip(RoundedCornerShape(16.bp))) {
                GridCardPicture(item)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.bp)) {
                SText(item.name.orEmpty(), size = 19.bsp, weight = if (focused) 800 else 700, color = SeedyColors.White, maxLines = 1)
                if (meta.isNotEmpty()) SText(meta, size = 16.bsp, color = SeedyColors.Text3, maxLines = 1)
            }
        }
    }
}

/** A grid card's picture and what's on it. By itself: the ring coming and going doesn't compose it again. */
@Composable
private fun BoxScope.GridCardPicture(item: BaseItemDto) {
    val viewer = LocalViewer.current
    val progress = item.inProgress
    CardArtwork(
        // As wide as Home's cards ask for: the picture is often on the TV already.
        viewer.images?.cardArt(item, 480, viewer.episodeImages), item.name.orEmpty(),
        ArtTitle(22.bsp, start = 16.bp, end = 50.bp, bottom = if (progress) 26.bp else 16.bp), Modifier.matchParentSize(),
    )
    if (item.userData?.played == true) WatchedMark(size = 34.bp, inset = 10.bp, check = 18.bp, stroke = 3f)
    if (progress) CardProgress(item.progress, side = 10.bp, bottom = 8.bp, height = 5.bp)
}

/**
 * A page's cards by key, and the one the remote is on (or was on when it left the page): it comes back there. Nothing
 * reads that while composing, so a move doesn't compose every card in view again.
 */
@Stable
class TvSpots<K : Any>(var last: K?) {
    private val cards = HashMap<K, FocusRequester>()

    /** Where to put the remote for the card [key]. */
    fun at(key: K): FocusRequester = cards.getOrPut(key) { FocusRequester() }

    /** Whether the remote is to land on the card [key]: the last one, else [first]. */
    fun lands(key: K, first: K? = null): Boolean = key == (last ?: first)

    /** The remote goes to the last card, else to [first], as soon as it's laid out. */
    suspend fun focusSoon(first: K? = null): Boolean = (last ?: first)?.let { at(it).focusSoon() } == true
}

@Composable
fun <K : Any> rememberTvSpots(first: K? = null): TvSpots<K> = rememberSaveable(saver = Saver<TvSpots<K>, K>({ it.last }, { TvSpots(it) })) { TvSpots(first) }

/**
 * A grid of [TvGridCard]s that keeps two rows ready past each edge of the screen, made while the remote rests: a move
 * onto the next row only scrolls to it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberTvGridState(): LazyGridState = rememberLazyGridState(remember { LazyLayoutCacheWindow(260.dp, 260.dp) })

/** The same for a page's list of rows, with [room] past each edge (about a row's height). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberTvListState(room: Dp): LazyListState = rememberLazyListState(remember(room) { LazyLayoutCacheWindow(room, room) })

/** For a row of cards in such a list: the [across] that fit on the screen are made ahead with it (else, only two). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberTvRowState(across: Int): LazyListState = rememberLazyListState(prefetchStrategy = remember(across) { LazyListPrefetchStrategy(across) })

/**
 * Brings a page's cards in [each] a frame: some twenty of them at once, as the page opens or its titles come, stop a
 * TV's screen for several frames. Every card is in the list from the start, holding its place ([TvArrival]); the one the
 * remote lands on is made on the first frame, then those after it. What the list readies ahead while nothing moves
 * is made whole, there and then.
 */
@Stable
class TvArrivals internal constructor(private val each: Int, private val scope: CoroutineScope, private val focus: FocusManager) {
    private val waiting = ArrayList<Arrival>()
    private var bringing: Job? = null

    /** The list is being laid out, and how many cards may still be made whole on the way. */
    private var layingOut = false
    private var room = 0
    private var opened = false

    /** The remote is on its way to what may not be in the list yet: a row made in part would send it to another column. */
    private var moving = false

    /** A card, or another piece of the page, holding its place until it has [come]. */
    internal inner class Arrival(var rank: Int) : RememberObserver {
        var come by mutableStateOf(false)

        override fun onRemembered() {
            waiting += this
            bring()
        }

        override fun onForgotten() {
            waiting -= this
        }

        override fun onAbandoned() = Unit
    }

    /** For a card being composed: null when it can be made at once. */
    internal fun card(first: Boolean): Arrival? {
        if (!layingOut || moving) return null
        if (first) for (above in waiting) if (above.rank == Next) above.rank = Above
        room--
        return if (first || room >= 0) null else Arrival(Next)
    }

    internal fun later() = Arrival(Later)

    /** Lays the list out. The page's first frame has the page itself to make: only the card for the remote with it. */
    internal fun <T> layOut(list: () -> T): T {
        // A row in the list.
        if (layingOut) return list()
        layingOut = true
        room = if (opened) each else 0
        opened = true
        try {
            return list()
        } finally {
            layingOut = false
        }
    }

    private fun bring() {
        if (bringing?.isActive == true) return
        // Undispatched: the very next frame already brings some.
        bringing = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            while (waiting.isNotEmpty()) withFrameNanos {
                repeat(each) {
                    val next = waiting.minByOrNull { it.rank } ?: return@repeat
                    waiting -= next
                    next.come = true
                }
            }
        }
    }

    private val cardsWaiting: Boolean get() = waiting.any { it.rank != Later }

    /** A key on the list. Before all the cards are there, a move waits for them: it would pass over those missing. */
    internal fun holds(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val to = when (e.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            Key.DirectionRight -> FocusDirection.Right
            else -> return false
        }
        if (!cardsWaiting) {
            startMove()
            return false
        }
        // A key held down asks again by itself.
        if (e.nativeKeyEvent.repeatCount == 0) scope.launch {
            while (cardsWaiting) withFrameNanos { }
            // The last ones are laid out by the next frame.
            withFrameNanos { }
            startMove()
            focus.moveFocus(to)
        }
        return true
    }

    /** What the move itself has the list make, before the next frame, is made whole. */
    private fun startMove() {
        moving = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) { withFrameNanos { moving = false } }
    }

    private companion object {
        /** In this order; [Above]: before the card the remote lands on. */
        const val Next = 0
        const val Above = 1
        const val Later = 2
    }
}

@Composable
fun rememberTvArrivals(each: Int = 3): TvArrivals {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    return remember(scope, focus, each) { TvArrivals(each, scope, focus) }
}

/** For the grid or list whose cards [arrivals] brings in, and for each row of cards in it. */
fun Modifier.bringsIn(arrivals: TvArrivals): Modifier = onPreviewKeyEvent(arrivals::holds).layout { measurable, room ->
    val list = arrivals.layOut { measurable.measure(room) }
    layout(list.width, list.height) { list.place(0, 0) }
}

/**
 * A card of such a list: [standIn], exactly as large, holds its place until it's made. [first]: the remote lands on it.
 * [later]: a piece of the page beside the list, made after the cards.
 */
@Composable
fun TvArrival(arrivals: TvArrivals, standIn: Modifier, first: Boolean = false, later: Boolean = false, content: @Composable () -> Unit) {
    val arrival = remember(arrivals) { if (later) arrivals.later() else arrivals.card(first) }
    if (arrival == null) {
        content()
        return
    }
    // A box of its own, as large before as after: the list isn't laid out again as the card comes.
    Box(if (arrival.come) Modifier else standIn, propagateMinConstraints = true) { if (arrival.come) content() }
}

private class Held<T>(var value: T)

/**
 * [value]; when it changes, as it was until this card's turn comes: for what changes every card in view at once. The same
 * again (the list asked for once more) stays the very same object, so the card isn't composed again.
 */
@Composable
fun <T> TvArrivals.inTurn(value: T): T {
    val held = remember(this) { Held(value) }
    if (held.value == value) return held.value
    val arrival = remember(this, value) { later() }
    if (arrival.come) held.value = value
    return held.value
}

/** What holds a [TvGridCard]'s place, as tall as the card: the lines under its picture are measured once for the page. */
@Stable
class TvCardRoom internal constructor(gap: Int, /** Its title's height. */ val title: Int, line: Int) {
    private val short = room(gap + title)
    private val tall = room(gap + title + line)

    /** For the card with [meta] under its title. */
    fun of(meta: String): Modifier = if (meta.isEmpty()) short else tall

    private fun room(words: Int) = Modifier.holdsRoom { width -> (width / (16f / 9f)).roundToInt() + words }.drawBehind {
        drawRoundRect(SeedyColors.Surface, size = Size(size.width, size.width * 9f / 16f), cornerRadius = CornerRadius(16.bp.toPx()))
    }
}

@Composable
fun rememberTvCardRoom(): TvCardRoom {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    return remember(measurer, density) {
        fun line(size: TextUnit, weight: Int) =
            measurer.measure("", BaseText.copy(fontSize = size, fontWeight = FontWeight(weight)), softWrap = false, maxLines = 1).size.height
        with(density) { TvCardRoom(12.bp.roundToPx(), line(19.bsp, 700), 2.bp.roundToPx() + line(16.bsp, 400)) }
    }
}

/** As wide as there's room for, and [tall] px for that width. */
fun Modifier.holdsRoom(tall: Density.(width: Int) -> Int): Modifier = layout { measurable, room ->
    val held = measurable.measure(Constraints.fixed(room.maxWidth, tall(room.maxWidth)))
    layout(held.width, held.height) { held.place(0, 0) }
}

/** A grid card's stand-in while the page loads, as tall as the cards to come. */
@Composable
fun TvCardSkeleton(room: TvCardRoom) {
    Box(
        room.of(" ").drawBehind {
            drawRoundRect(
                SeedyColors.Surface, Offset(0f, size.width * 9f / 16f + 14.bp.toPx()), Size(160.bp.toPx(), 16.bp.toPx()), CornerRadius(8.bp.toPx()),
            )
        },
    )
}

/** The library's views and Favorites' groups: 52 px tabs, the current one brighter; light with dark text when focused. */
@Composable
fun TvTab(label: String, current: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, count: String? = null) {
    TvPressable(onClick, modifier) { focused ->
        Row(
            Modifier.focusScale(focused, 1.04f).height(52.bp).clip(RoundedCornerShape(15.bp))
                .background(if (focused) SeedyColors.Inverse else if (current) Color.White.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.07f))
                .padding(horizontal = 22.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.bp),
        ) {
            val ink = if (focused) SeedyColors.InkInverse else SeedyColors.White
            SText(label, size = 19.bsp, weight = if (current || focused) 800 else 600, color = ink, maxLines = 1)
            if (count != null) SText(count, size = 16.bsp, weight = 600, color = if (focused) Color(0xFF5A5A5A) else SeedyColors.Text3, maxLines = 1)
        }
    }
}

/** The library's 56 px tools (sort, filters, shuffle); [badge] counts the filters that are on. */
@Composable
fun TvToolButton(icon: IconDef, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, badge: Int = 0) {
    TvPressable(onClick, modifier) { focused ->
        Row(
            Modifier.focusScale(focused, 1.04f).height(56.bp).clip(RoundedCornerShape(16.bp))
                .background(if (focused) SeedyColors.Inverse else Color.White.copy(alpha = 0.1f))
                .padding(start = 22.bp, end = if (badge > 0) 16.bp else 22.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.bp),
        ) {
            val ink = if (focused) SeedyColors.InkInverse else SeedyColors.White
            SIcon(icon, size = 22.bp, color = ink)
            SText(label, size = 19.bsp, weight = 700, color = ink, maxLines = 1)
            if (badge > 0) {
                Box(Modifier.height(28.bp).background(LocalAccent.current, CircleShape).padding(horizontal = 8.bp), contentAlignment = Alignment.Center) {
                    SText("$badge", size = 15.bsp, weight = 800, color = SeedyColors.InkInverse)
                }
            }
        }
    }
}

/**
 * A panel at the right of the screen over a dimmed page (sort and filter choices): the remote lands on its first
 * choice, Back or Left closes it (a choice that uses Left itself, such as a count, keeps it).
 */
@Composable
fun TvSidePanel(title: String, onDismiss: () -> Unit, width: Dp = 620.bp, content: @Composable ColumnScope.(first: FocusRequester) -> Unit) {
    BackHandler(onBack = onDismiss)
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color(0xC7050505))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width).shadow(30.bp).background(Color(0xFF141414))
                .onKeyEvent { e ->
                    if (e.key != Key.DirectionLeft || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    onDismiss()
                    true
                }
                .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
                .verticalScroll(rememberScrollState()).padding(horizontal = 48.bp, vertical = 64.bp),
            verticalArrangement = Arrangement.spacedBy(10.bp),
        ) {
            SText(title, Modifier.padding(bottom = 18.bp), size = 34.bsp, weight = 900, color = SeedyColors.White)
            content(first)
        }
    }
    LaunchedEffect(Unit) { first.focusSoon() }
}

/** One choice in a [TvSidePanel]: a check when it's on; an [icon] before the label (a title's short menu). */
@Composable
fun TvChoice(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, sub: String? = null, icon: IconDef? = null) {
    TvPressable(onClick, modifier) { focused ->
        Row(
            Modifier.fillMaxWidth().height(if (sub != null) 76.bp else 64.bp).focusRing(focused, radius = 18.bp, gap = 3.bp, ring = 4.bp, gapColor = Color(0xFF141414))
                .clip(RoundedCornerShape(18.bp)).background(if (focused) SeedyColors.Inverse else Color.Transparent).padding(horizontal = 22.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp),
        ) {
            val ink = if (focused) SeedyColors.InkInverse else SeedyColors.White
            if (icon != null) SIcon(icon, size = 28.bp, color = ink)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.bp)) {
                SText(label, size = 21.bsp, weight = if (on || focused) 800 else 600, color = ink, maxLines = 1)
                if (sub != null) SText(sub, size = 16.bsp, color = if (focused) Color(0xFF5A5A5A) else SeedyColors.Text3, maxLines = 1)
            }
            if (on) SIcon(WebIcons.Check, size = 24.bp, color = if (focused) SeedyColors.InkInverse else LocalAccent.current, stroke = 2.8f)
        }
    }
}

/** A panel's group label (12 px-style capitals, as the phone's sheets). */
@Composable
fun TvPanelLabel(text: String) {
    SText(text, Modifier.padding(top = 22.bp, bottom = 4.bp), size = 16.bsp, weight = 800, tracking = 0.1f, color = SeedyColors.Text3, uppercase = true)
}

/** Message for an empty or failed page. */
@Composable
fun TvMessage(title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 80.bp), verticalArrangement = Arrangement.spacedBy(12.bp)) {
        SText(title, size = 30.bsp, weight = 900, color = SeedyColors.White)
        SText(text, size = 21.bsp, color = SeedyColors.Text2)
    }
}

/**
 * Room for the focus ring around a row that clips (a lazy row): the row is [room] bigger on every side than the place
 * it takes, so give it contentPadding of [room] and its cards sit exactly where the board has them.
 */
fun Modifier.ringRoom(room: Dp): Modifier = this.layout { measurable, c ->
    val r = room.roundToPx()
    val p = measurable.measure(
        c.copy(
            minWidth = c.minWidth + 2 * r, maxWidth = if (c.hasBoundedWidth) c.maxWidth + 2 * r else c.maxWidth,
            minHeight = c.minHeight + 2 * r, maxHeight = if (c.hasBoundedHeight) c.maxHeight + 2 * r else c.maxHeight,
        ),
    )
    layout(p.width - 2 * r, p.height - 2 * r) { p.place(-r, -r) }
}

