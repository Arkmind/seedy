package io.github.arkmind.seedy.tv.home

import io.github.arkmind.seedy.tv.parts.rememberRowGlide
import io.github.arkmind.seedy.tv.wrapped.TvWrappedBanner

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.arkmind.seedy.core.feature.HomeViewModel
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
import io.github.arkmind.seedy.core.requests.SeerrTitle
import io.github.arkmind.seedy.tv.browse.TvQuickChoice
import io.github.arkmind.seedy.tv.browse.TvQuickExtras
import io.github.arkmind.seedy.tv.browse.tvQuickHold
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.tv.parts.CardRowRingRoom
import io.github.arkmind.seedy.tv.parts.NoFocusScroll
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.animatedSize
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.parts.maybeFocus
import io.github.arkmind.seedy.tv.parts.rememberSettled
import io.github.arkmind.seedy.tv.requests.TitleCard
import io.github.arkmind.seedy.tv.requests.TitleCardSkeleton
import io.github.arkmind.seedy.tv.requests.titleAction
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.components.WatchedMark
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID
import kotlin.math.min


/** No card to go back to (the row emptied): the remote goes to the first row's first card. */
private val NoCard = UUID(0, 0)

/** What the hero shows: a title and why it's there (the focused card's row, or Seedy's featured reason). */
private data class HeroPick(val item: BaseItemDto, val reason: String)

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
    val list = rememberLazyListState()
    val glide = rememberRowGlide(list)
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        Backdrop { hero()?.item }
        Column(Modifier.fillMaxSize().padding(start = RailInset, top = 104.bp), verticalArrangement = Arrangement.spacedBy(44.bp - CardRowRingRoom)) {
            Hero(hero, loading = state.loading || rows.firstOrNull()?.loading == true)
            // Rows are 44 px apart on the board; each card row keeps 12 px above and below for the focus ring, taken from the gaps.
            // The list doesn't follow focus by itself (it would scroll just enough to show the card, leaving the row
            // above half in view): the row in use is scrolled to the top instead, title and all.
            val cardRows = LocalBringIntoViewSpec.current
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoFocusScroll) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(44.bp - CardRowRingRoom * 2), contentPadding = PaddingValues(bottom = 200.bp)) {
                // December: Seedy Wrapped's card first (Up from the first row), the rows under it.
                val banner = state.wrapped
                if (banner != null) item(key = "wrapped") {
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
                itemsIndexed(rows, key = { _, r -> r.row.id }) { index, row ->
                    if (row.loading || (inOrder && index >= state.placedRows)) RowSkeleton(landing = index == 0 && !landed, posters = row.seerrRow)
                    else TvRow(
                        row = row,
                        active = index == focusedRow,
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

/** A card's place on Home, to come back to. */
private fun spotOf(row: HomeViewModel.Row, item: BaseItemDto) = "${row.row.id}|${item.id}"
private fun spotOf(row: HomeViewModel.Row, title: SeerrTitle) = "${row.row.id}|${title.mediaType}:${title.tmdbId}"

/** How wide Home asks for a title's backdrop; its page shows that one until its own, larger, is in. */
internal const val TvBackdropWidth = 1480

/**
 * The focused title's backdrop at the top right, faded into the page on its left and bottom. It follows the remote once
 * it rests on a card: the pictures passed on the way aren't loaded (each is as heavy as a dozen cards).
 */
@Composable
private fun Backdrop(item: () -> BaseItemDto?) {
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
        Modifier.fillMaxWidth().wrapContentWidth(Alignment.End).size(1480.bp, 760.bp).drawWithCache {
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

/** A backdrop on its way in, or in place; [blank]: none (or it can't be had), the page's colour covers the one before. */
private class Picture(val url: String?) {
    var blank by mutableStateOf(url == null)
    var loaded by mutableStateOf(url == null)
}

/**
 * The hero always takes 272 px, so the rows under it stay put. A title on two lines runs on into the gap above the
 * rows (up to 304 px), and past that the overview gives up lines: the time left is never the one cut.
 */
@Composable
private fun Hero(hero: () -> HeroPick?, loading: Boolean) {
    val pick = rememberSettled(quiet = 150, value = hero).value
    Column(Modifier.width(900.bp).height(272.bp).wrapContentHeight(Alignment.Top, unbounded = true).heightIn(max = 304.bp), verticalArrangement = Arrangement.spacedBy(14.bp)) {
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
            SText(it, Modifier.width(820.bp).weight(1f, fill = false), size = 22.bsp, lineHeight = 1.5f, color = SeedyColors.TextHero, maxLines = 2)
        }
        val progress = item.progress
        if (progress > 0f && item.userData?.played != true) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
                Box(Modifier.size(300.bp, 6.bp).clip(RoundedCornerShape(3.bp)).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(SeedyColors.White))
                }
                SText(timeLeft(item.remainingSeconds), size = 18.bsp, color = SeedyColors.Text2)
            }
        }
    }
}

/** A piece of the page still on its way. */
@Composable
private fun Block(width: Dp, height: Dp, modifier: Modifier = Modifier) =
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
            Modifier.padding(vertical = CardRowRingRoom).fillMaxWidth().wrapContentWidth(Alignment.Start, unbounded = true),
            horizontalArrangement = Arrangement.spacedBy(28.bp), verticalAlignment = Alignment.CenterVertically,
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

/**
 * 80 px, or smaller (down to 52 px) so the title fits the hero's 900 px on one line where it can: two lines
 * cost the hero its spare room. Noto Sans Black capitals run about 0.72 em.
 */
private fun heroSize(title: String): TextUnit {
    val fit = 900f / (title.length.coerceAtLeast(4) * 0.72f)
    // In steps of 4 px: letters already drawn at a size are used again, where a size per title draws them all anew.
    return ((fit.coerceIn(52f, 80f) / 4f).toInt() * 4 / 2f).sp
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvRow(
    row: HomeViewModel.Row,
    active: Boolean,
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
    Column(Modifier.padding(top = CardRowRingRoom), verticalArrangement = Arrangement.spacedBy(18.bp - CardRowRingRoom)) {
        SText(row.title, size = 24.bsp, weight = 800, color = if (active) SeedyColors.White else SeedyColors.TextHero, maxLines = 1)
        val items = row.items.orEmpty()
        CompositionLocalProvider(LocalBringIntoViewSpec provides cardScroll) {
        // Room on the left too, so the first card's ring isn't cut.
        LazyRow(
            Modifier.offset(x = -CardRowRingRoom),
            state = cards,
            horizontalArrangement = Arrangement.spacedBy(28.bp),
            // Posters grow when focused: keep their tops in line, as on the Requests place.
            verticalAlignment = if (row.seerrRow) Alignment.Top else Alignment.CenterVertically,
            contentPadding = PaddingValues(start = CardRowRingRoom, end = 96.bp, top = CardRowRingRoom, bottom = CardRowRingRoom),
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
                    )
                }
            }
            itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
                TvCard(
                    item = item,
                    kind = row.row.kind,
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
 */
@Composable
private fun TvCard(
    item: BaseItemDto,
    kind: String,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    /** The remote is about to land on it: it has its size under the remote from the start. */
    landing: Boolean = false,
    extras: TvQuickExtras? = null,
) {
    val viewer = LocalViewer.current
    // The remote's Play key starts the title straight away; OK opens its page.
    val playable = item.type in Playable
    val keys = Modifier.onKeyEvent { e ->
        if (playable && e.type == KeyEventType.KeyDown && (e.key == Key.MediaPlay || e.key == Key.MediaPlayPause)) { onPlay(); true } else false
    }
    TvPressable(onClick, modifier.onFocusChanged { if (it.isFocused) onFocus() }.then(keys).tvQuickHold(item, extras)) { focused ->
        val width = animateDpAsState(if (focused || landing) CardFocused else CardWidth, label = "card")
        Box(
            Modifier.animatedSize({ width.value }, { it * 9f / 16f }).focusRing(focused, radius = 18.bp, gap = 4.bp, ring = 5.bp)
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
            Column(Modifier.align(Alignment.BottomStart).padding(start = 20.bp, end = 20.bp, bottom = 22.bp), verticalArrangement = Arrangement.spacedBy(2.bp)) {
                SText(item.cardTitle, size = 22.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                val meta = cardMeta(item, kind)
                if (meta.isNotEmpty()) SText(meta, size = 16.bsp, color = SeedyColors.TextHero, maxLines = 1)
            }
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
