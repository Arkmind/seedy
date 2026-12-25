package io.github.arkmind.seedy.tv.home

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.format.cardTitle
import io.github.arkmind.seedy.core.format.episodeShort
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.progress
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.format.year
import io.github.arkmind.seedy.core.format.yearRange
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.requests.SeerrTitle
import io.github.arkmind.seedy.tv.browse.TvQuickChoice
import io.github.arkmind.seedy.tv.browse.TvQuickExtras
import io.github.arkmind.seedy.tv.browse.tvQuickHold
import io.github.arkmind.seedy.tv.parts.CardRowRingRoom
import io.github.arkmind.seedy.tv.parts.NoFocusScroll
import io.github.arkmind.seedy.tv.parts.RowGrowth
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.parts.maybeFocus
import io.github.arkmind.seedy.tv.parts.rememberGrowingCard
import io.github.arkmind.seedy.tv.parts.rememberRowGlide
import io.github.arkmind.seedy.tv.parts.rememberRowGrowth
import io.github.arkmind.seedy.tv.requests.TitleCard
import io.github.arkmind.seedy.tv.requests.TitleCardSkeleton
import io.github.arkmind.seedy.tv.requests.titleAction
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.tv.wrapped.TvWrappedBanner
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.components.WatchedMark
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** No card to go back to (the row emptied): the remote goes to the first row's first card. */
private val NoCard = UUID(0, 0)

/**
 * Board "Android TV · Home": the hero describes whatever the remote is on, over that title's backdrop; the rows sit
 * under it and scroll so the row in use is always the first one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvHomeScreen(
    state: HomeViewModel.State,
    onOpen: (BaseItemDto) -> Unit,
    onPlay: (BaseItemDto) -> Unit = {},
    firstCard: FocusRequester = remember { FocusRequester() },
    onSeerr: (SeerrTitle) -> Unit = {},
    /** A Continue watching card's lines in its short menu (hold OK, or the Menu key): mark watched (true) or take out of the row (false). */
    onFinish: ((BaseItemDto, Boolean, (Boolean) -> Unit) -> Unit)? = null,
    /** December's Seedy Wrapped card over the rows: opens that year. */
    onWrapped: (Int) -> Unit = {},
) {
    val rows = state.visibleRows
    // The card the remote goes to once a Continue watching card leaves the row.
    var refocus by remember { mutableStateOf<UUID?>(null) }
    val cardFocus = remember { mutableMapOf<UUID, FocusRequester>() }
    // The card the remote is on ("row|title"), kept while another page is open: Back returns to it.
    var spot by rememberSaveable { mutableStateOf<String?>(null) }
    val returnTo = remember { spot?.takeIf { s -> rows.any { r -> r.items.orEmpty().any { spotOf(r, it) == s } || r.seerr.orEmpty().any { spotOf(r, it) == s } } } }
    val returnCard = remember { FocusRequester() }
    // The first row goes back to its first card, for the remote to land on.
    var toStart by remember { mutableStateOf(false) }
    // Read only where the hero and the backdrop are drawn: the rows don't compose again on each move.
    val pick = remember {
        mutableStateOf(rows.firstNotNullOfOrNull { r -> r.items?.firstOrNull { returnTo != null && spotOf(r, it) == returnTo }?.let { HeroPick(it, r.title) } })
    }
    var focusedRow by remember { mutableIntStateOf(rows.indexOfFirst { r -> returnTo?.startsWith(r.row.id + "|") == true }.coerceAtLeast(0)) }
    // Rows show in order, so one that turns out empty goes unseen instead of moving those under it; up to a point, as
    // a row can take long (Seerr's, when it doesn't answer). Not on coming back: the remote returns to a card there.
    var inOrder by remember { mutableStateOf(returnTo == null) }
    LaunchedEffect(state.loading) {
        if (!state.loading) { delay(1500); inOrder = false }
    }
    val firstLoaded = rows.firstOrNull()?.items?.firstOrNull()
    // Seedy's featured title only when the first row has none to show: the remote lands on that row's first card.
    val resting = remember(state) {
        firstLoaded?.let { HeroPick(it, rows.first().title) }
            ?: state.featured?.firstOrNull()?.takeIf { state.placedRows > 0 || rows.isEmpty() }?.let { HeroPick(it.item, it.reasonText) }
    }
    // Until the remote lands on the first card, that card (or its stand-in) already has the size it takes under it.
    var landed by remember { mutableStateOf(returnTo != null) }
    val hero = { pick.value ?: resting }
    val waiting = rememberUpdatedState(state.loading || inOrder)
    val list = rememberLazyListState(cacheWindow = remember { RowsAtHand { waiting.value } })
    val glide = rememberRowGlide(list)
    val scope = rememberCoroutineScope()

    // On the page's colour the whole app is painted with: painting it here too was one full screen more on each frame.
    Box(Modifier.fillMaxSize()) {
        Backdrop { hero()?.item }
        Column(Modifier.fillMaxSize().padding(start = RailInset, top = 104.bp), verticalArrangement = Arrangement.spacedBy(44.bp - CardRowRingRoom)) {
            Hero(hero, loading = state.loading || rows.firstOrNull()?.loading == true)
            // Rows are 44 px apart on the board; each card row keeps 12 px above and below for the focus ring, taken from the gaps.
            // The list doesn't follow focus by itself (it would scroll just enough to show the card, leaving the row
            // above half in view): the row in use is scrolled to the top instead, title and all.
            val cardRows = LocalBringIntoViewSpec.current
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoFocusScroll) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(44.bp - CardRowRingRoom * 2),
                contentPadding = PaddingValues(bottom = 200.bp), overscrollEffect = null,
            ) {
                // December: Seedy Wrapped's card first (Up from the first row), the rows under it.
                val banner = state.wrapped
                if (banner != null) item(key = "wrapped", contentType = "wrapped") {
                    TvWrappedBanner(
                        banner, { onWrapped(banner.year) }, Modifier.padding(top = CardRowRingRoom, bottom = CardRowRingRoom),
                        onFocus = {
                            focusedRow = -1
                            scope.launch { glide.to(0) }
                        },
                    )
                }
                if (state.loading && rows.isEmpty()) items(3, key = { "loading$it" }) { RowSkeleton(landing = it == 0) }
                val first = if (banner != null) 1 else 0
                itemsIndexed(rows, key = { _, r -> r.row.id }, contentType = { _, r -> if (r.seerrRow) "posters" else "cards" }) { index, row ->
                    if (row.loading || (inOrder && index >= state.placedRows)) RowSkeleton(landing = index == 0 && !landed, posters = row.seerrRow)
                    else TvRow(
                        row = row,
                        active = { index == focusedRow },
                        firstCard = if (index == 0) firstCard else null,
                        onFocus = { item, at ->
                            // Seerr's titles aren't in the library, so the hero stays on the last one that is.
                            if (item != null) pick.value = HeroPick(item, row.title)
                            spot = at
                            if (focusedRow != index) {
                                // Back from the Wrapped card to the first row: the card stays in view.
                                val toTop = focusedRow == -1 && index == 0
                                focusedRow = index
                                if (!toTop) scope.launch { glide.to(index + first) }
                            }
                        },
                        onOpen = onOpen,
                        onPlay = onPlay,
                        onSeerr = onSeerr,
                        cardScroll = cardRows,
                        returnTo = returnTo,
                        returnCard = returnCard,
                        toStart = toStart && index == 0,
                        landing = index == 0 && !landed,
                        continuing = if (row.row.kind == "continue" && onFinish != null) { item ->
                            fun finish(watched: Boolean) {
                                // The card goes: the remote moves to the one after it (or before it, at the end of the row).
                                val cards = rows.firstOrNull { it.row.kind == "continue" }?.items.orEmpty()
                                val at = cards.indexOfFirst { it.id == item.id }
                                val neighbour = cards.getOrNull(at + 1) ?: cards.getOrNull(at - 1)
                                onFinish(item, watched) { ok -> if (ok) refocus = neighbour?.id ?: NoCard }
                            }
                            TvQuickExtras(
                                watched = { finish(true) },
                                more = listOf(TvQuickChoice(WebIcons.Close, t("Remove from Continue watching"), t("Starts from the beginning next time")) { finish(false) }),
                            )
                        } else null,
                        focusFor = { id -> if (row.row.kind == "continue") cardFocus.getOrPut(id) { FocusRequester() } else null },
                    )
                }
            }
            }
        }
    }
    // The rows came again (in another language, or a mark set): the hero says what the card under the remote says now.
    LaunchedEffect(rows) {
        for (r in rows) r.items?.firstOrNull { spotOf(r, it) == spot }?.let { pick.value = HeroPick(it, r.title) }
    }
    LaunchedEffect(refocus) {
        val id = refocus ?: return@LaunchedEffect
        if (cardFocus[id]?.focusSoon() != true) firstCard.focusSoon()
        refocus = null
    }
    LaunchedEffect(firstLoaded != null) {
        if (firstLoaded == null) return@LaunchedEffect
        if (returnTo != null) {
            // Its row may have moved meanwhile (one above it emptied).
            withFrameNanos { }
            if (list.layoutInfo.visibleItemsInfo.none { it.key == rows.getOrNull(focusedRow)?.row?.id }) {
                list.scrollToItem(focusedRow + if (state.wrapped != null) 1 else 0)
            }
            if (returnCard.focusSoon()) return@LaunchedEffect
        }
        // Another page was open and the card is gone (watched, removed): the first one, which may be out of view.
        if (spot != null) {
            focusedRow = 0
            pick.value = null
            toStart = true
            list.scrollToItem(0)
        }
        firstCard.focusSoon()
        landed = true
        toStart = false
    }
    // Tells Android when Home can be used, so it readies what the launch needs (and launches can be timed).
    ReportDrawnWhen { firstLoaded != null }
}

/**
 * The rows kept ready past those in view: two the way the remote goes, put together while nothing moves instead of on
 * the frames that bring them in, and the one it comes from (Up used to wait for that row's cards to be made again).
 * While the titles come in ([waiting]), only the next one, once the list moves.
 */
@OptIn(ExperimentalFoundationApi::class)
private class RowsAtHand(private val waiting: () -> Boolean) : LazyLayoutCacheWindow {
    // A row and the gap under it take 331 px; one that shows in part counts for what's left of it.
    override fun Density.calculateAheadWindow(viewport: Int): Int = if (waiting()) 1 else 660.bp.roundToPx()
    override fun Density.calculateBehindWindow(viewport: Int): Int = 200.bp.roundToPx()
}

/** A card's place on Home, to come back to. */
private fun spotOf(row: HomeViewModel.Row, item: BaseItemDto) = "${row.row.id}|${item.id}"
private fun spotOf(row: HomeViewModel.Row, title: SeerrTitle) = "${row.row.id}|${title.mediaType}:${title.tmdbId}"

/** A piece of the page still on its way. */
@Composable
internal fun Block(width: Dp, height: Dp, modifier: Modifier = Modifier) =
    Box(modifier.size(width, height).background(SeedyColors.Surface, RoundedCornerShape(8.bp)))

/**
 * A [TvRow]'s stand-in while it loads, exactly as tall: its titles come in without moving the page. [landing]: the row
 * the remote lands on, its first card as large as it gets there. Without the row's name: it may go, if it has no titles.
 */
@Composable
private fun RowSkeleton(landing: Boolean = false, posters: Boolean = false) {
    Column(Modifier.padding(top = CardRowRingRoom), verticalArrangement = Arrangement.spacedBy(18.bp - CardRowRingRoom)) {
        Box(contentAlignment = Alignment.CenterStart) {
            SText("", size = 24.bsp, weight = 800, maxLines = 1)
            Block(240.bp, 20.bp)
        }
        Row(
            Modifier.padding(vertical = CardRowRingRoom).fillMaxWidth().wrapContentWidth(Alignment.Start, unbounded = true)
                .then(if (posters) Modifier else Modifier.height(CardFocused * 9f / 16f)),
            // A row the remote isn't on keeps its cards right under its name.
            horizontalArrangement = Arrangement.spacedBy(28.bp), verticalAlignment = if (landing) Alignment.CenterVertically else Alignment.Top,
        ) {
            if (posters) repeat(8) { TitleCardSkeleton() }
            else repeat(5) { i ->
                val width = if (landing && i == 0) CardFocused else CardWidth
                Box(Modifier.size(width, width * 9f / 16f).background(SeedyColors.Surface, RoundedCornerShape(18.bp)))
            }
        }
    }
}

/** The board's landscape card, at rest and under the remote. */
private val CardWidth = 384.bp
private val CardFocused = 420.bp
private const val CardGrown = 420f / 384f

/** A card grows from its left edge, up and down alike. */
private val LeftMiddle = TransformOrigin(0f, 0.5f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvRow(
    row: HomeViewModel.Row,
    /** The remote is on it; read while drawing, so nothing is composed again when it moves. */
    active: () -> Boolean,
    firstCard: FocusRequester?,
    /** The title under the remote (null: one of Seerr's) and its place ([spotOf]). */
    onFocus: (BaseItemDto?, String) -> Unit,
    onOpen: (BaseItemDto) -> Unit,
    onPlay: (BaseItemDto) -> Unit,
    onSeerr: (SeerrTitle) -> Unit,
    cardScroll: BringIntoViewSpec,
    /** The card to come back to ([spotOf]) and its focus. */
    returnTo: String? = null,
    returnCard: FocusRequester? = null,
    toStart: Boolean = false,
    landing: Boolean = false,
    continuing: ((BaseItemDto) -> TvQuickExtras)? = null,
    focusFor: (UUID) -> FocusRequester? = { null },
) {
    // A row scrolling in from below gets its cards ready ahead: as many as fit across.
    val cards = rememberLazyListState(prefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 5) })
    LaunchedEffect(toStart) { if (toStart) cards.scrollToItem(0) }
    val growth = rememberRowGrowth()
    Column(Modifier.padding(top = CardRowRingRoom), verticalArrangement = Arrangement.spacedBy(18.bp - CardRowRingRoom)) {
        BasicText(
            row.title, style = BaseText.copy(fontSize = 24.bsp, fontWeight = FontWeight(800)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            color = { if (active()) SeedyColors.White else SeedyColors.TextHero },
        )
        val items = row.items.orEmpty()
        CompositionLocalProvider(LocalBringIntoViewSpec provides cardScroll) {
        // Room on the left too, so the first card's ring isn't cut. As tall as the card under the remote gets, always: a
        // row that isn't in use has its smaller cards drawn at the top of that, right under its name.
        val sink = (CardFocused - CardWidth) * 9f / 32f
        LazyRow(
            Modifier.offset(x = -CardRowRingRoom).then(
                if (row.seerrRow) Modifier
                else Modifier.height(CardFocused * 9f / 16f + CardRowRingRoom * 2).graphicsLayer { translationY = -(sink.toPx() * (1f - growth.any)).roundToInt().toFloat() },
            ),
            state = cards,
            horizontalArrangement = Arrangement.spacedBy(28.bp),
            // Posters grow when focused: keep their tops in line, as on the Requests place.
            verticalAlignment = if (row.seerrRow) Alignment.Top else Alignment.CenterVertically,
            // The last cards move over for the one under the remote: room for that at the end.
            contentPadding = PaddingValues(
                start = CardRowRingRoom, end = 96.bp + if (row.seerrRow) 0.bp else CardFocused - CardWidth, top = CardRowRingRoom, bottom = CardRowRingRoom,
            ),
            overscrollEffect = null,
        ) {
            if (row.seerrRow) {
                // Discover and Upcoming movies: the Requests place's posters; OK opens the title.
                itemsIndexed(row.seerr.orEmpty(), key = { _, it -> "${it.mediaType}:${it.tmdbId}" }) { i, title ->
                    TitleCard(
                        title, row.row.kind == "upcomingMovies",
                        titleAction(title),
                        onClick = { onSeerr(title) },
                        modifier = (if (i == 0 && firstCard != null) Modifier.focusRequester(firstCard) else Modifier)
                            .maybeFocus(returnCard.takeIf { returnTo != null && spotOf(row, title) == returnTo })
                            .onFocusChanged { if (it.isFocused) onFocus(null, spotOf(row, title)) },
                        growth = growth, index = i,
                    )
                }
            }
            itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
                TvCard(
                    item = item,
                    kind = row.row.kind,
                    growth = growth,
                    index = i,
                    modifier = (if (i == 0 && firstCard != null) Modifier.focusRequester(firstCard) else Modifier)
                        .maybeFocus(focusFor(item.id)).maybeFocus(returnCard.takeIf { returnTo != null && spotOf(row, item) == returnTo }),
                    landing = landing && i == 0,
                    onFocus = { onFocus(item, spotOf(row, item)) },
                    onClick = { onOpen(item) },
                    onPlay = { onPlay(item) },
                    extras = remember(item, continuing) { continuing?.takeIf { item.inProgress }?.invoke(item) },
                )
            }
        }
        }
    }
}

/**
 * The board's 384 px landscape card; the focused one widens to 420 px inside the white ring. Holding OK, or the
 * remote's Menu key, opens its short menu, with Continue watching's own lines ([extras]).
 *
 * The remote coming or going composes and measures nothing: the picture is drawn larger ([RowGrowth]), and the texts,
 * which keep their size, move with its bottom left corner.
 */
@Composable
private fun TvCard(
    item: BaseItemDto,
    kind: String,
    growth: RowGrowth,
    /** Its place in the row. */
    index: Int,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    /** The remote is about to land on it: it has its size under the remote from the start. */
    landing: Boolean = false,
    extras: TvQuickExtras? = null,
) {
    val viewer = LocalViewer.current
    val card = rememberGrowingCard(growth, index, grown = landing)
    // The remote's Play key starts the title straight away; OK opens its page.
    val playable = item.type in Playable
    val keys = Modifier.onKeyEvent { e ->
        if (playable && e.type == KeyEventType.KeyDown && (e.key == Key.MediaPlay || e.key == Key.MediaPlayPause)) { onPlay(); true } else false
    }
    Box(
        modifier.onFocusChanged {
            if (it.isFocused != card.focused) {
                card.focused = it.isFocused
                growth.grow(card, it.isFocused)
            }
            if (it.isFocused) onFocus()
        }.then(keys).tvQuickHold(item, extras).clickable(interactionSource = null, indication = null, onClick = onClick).size(CardWidth, CardWidth * 9f / 16f),
    ) {
        Box(
            Modifier.matchParentSize().graphicsLayer {
                val scale = 1f + (CardGrown - 1f) * card.size
                scaleX = scale
                scaleY = scale
                transformOrigin = LeftMiddle
                translationX = ((CardFocused - CardWidth).toPx() * growth.before(card)).roundToInt().toFloat()
            }
                // Drawn that much larger: 4 and 5 px on screen.
                .focusRing({ card.focused }, radius = 18.bp, gap = 4.bp / CardGrown, ring = 5.bp / CardGrown)
                .clip(RoundedCornerShape(18.bp)),
        ) {
            Artwork(viewer.images?.landscape(item, 480, viewer.episodeImages), Modifier.matchParentSize())
            // The top 45% has no shade: it isn't drawn there.
            Box(
                Modifier.matchParentSize().drawWithCache {
                    val from = size.height * 0.45f
                    val shade = Brush.verticalGradient(listOf(Color.Transparent, Color(0xD90A0A0A)), startY = from, endY = size.height)
                    onDrawBehind { drawRect(shade, Offset(0f, from), Size(size.width, size.height - from)) }
                },
            )
            // The library cards' ✓, except on Continue watching and Next up.
            if (item.userData?.played == true && kind != "continue" && kind != "nextup") WatchedMark(size = 34.bp, inset = 10.bp, check = 18.bp, stroke = 3f)
            val progress = item.progress
            if (progress > 0f && item.userData?.played != true) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(start = 20.bp, end = 20.bp, bottom = 10.bp).fillMaxWidth().height(5.bp)
                        .clip(RoundedCornerShape(3.bp)).background(Color.White.copy(alpha = 0.24f)),
                ) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(SeedyColors.White))
                }
            }
        }
        // Apart from the picture: letters drawn at a size of their own on each frame would all be made again.
        Column(
            Modifier.align(Alignment.BottomStart).graphicsLayer {
                translationX = ((CardFocused - CardWidth).toPx() * growth.before(card)).roundToInt().toFloat()
                translationY = ((CardFocused - CardWidth).toPx() * 9f / 32f * card.size).roundToInt().toFloat()
            }.padding(start = 20.bp, end = 20.bp, bottom = 22.bp),
            verticalArrangement = Arrangement.spacedBy(2.bp),
        ) {
            SText(item.cardTitle, size = 22.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
            val meta = cardMeta(item, kind)
            if (meta.isNotEmpty()) SText(meta, size = 16.bsp, color = SeedyColors.TextHero, maxLines = 1)
        }
    }
}

private val Playable = setOf(BaseItemKind.MOVIE, BaseItemKind.EPISODE, BaseItemKind.VIDEO, BaseItemKind.TV_CHANNEL)

/** "S3 · E2 · 34 min left", "1 h 12 min left", "Series · 2023". */
private fun cardMeta(item: BaseItemDto, kind: String): String {
    val inProgress = item.progress > 0f && item.userData?.played != true
    return when {
        item.type == BaseItemKind.EPISODE -> join(item.episodeShort, if (inProgress) timeLeft(item.remainingSeconds) else item.name)
        inProgress -> timeLeft(item.remainingSeconds)
        kind == "mymedia" -> ""
        item.type == BaseItemKind.SERIES -> join(t("Series"), item.yearRange)
        item.type == BaseItemKind.MOVIE -> join(t("Movie"), item.year)
        else -> item.yearRange
    }
}
