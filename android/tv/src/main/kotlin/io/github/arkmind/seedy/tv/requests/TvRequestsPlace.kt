package io.github.arkmind.seedy.tv.requests

import io.github.arkmind.seedy.core.session.UserSession
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.feature.RequestsViewModel
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.starRating
import io.github.arkmind.seedy.core.format.uuidOf
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.requests.RequestFormat
import io.github.arkmind.seedy.core.requests.SeerrRequest
import io.github.arkmind.seedy.core.requests.SeerrTitle
import io.github.arkmind.seedy.core.requests.TitlesKind
import io.github.arkmind.seedy.core.seedy.tmdbImage
import io.github.arkmind.seedy.tv.browse.TvArrival
import io.github.arkmind.seedy.tv.browse.bringsIn
import io.github.arkmind.seedy.tv.browse.rememberTvArrivals
import io.github.arkmind.seedy.tv.browse.rememberTvListState
import io.github.arkmind.seedy.tv.browse.rememberTvRowState
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.nav.TvNav
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.parts.CardRowRingRoom
import io.github.arkmind.seedy.tv.parts.FocusWhen
import io.github.arkmind.seedy.tv.parts.NoFocusScroll
import io.github.arkmind.seedy.tv.parts.RowGrowth
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.TvToast
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusScale
import io.github.arkmind.seedy.tv.parts.rememberGrowingCard
import io.github.arkmind.seedy.tv.parts.rememberRowGlide
import io.github.arkmind.seedy.tv.parts.rememberRowGrowth
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import io.github.arkmind.seedy.ui.theme.toneColour
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

/** What OK does on a Discover card. */
enum class TitleAction { Open, Details }

/** What the Requests place does; the route wires these to the view model and navigation. */
class TvRequestsActions(
    val onSearch: () -> Unit = {},
    val onTitle: (SeerrTitle) -> Unit = {},
    val onRequest: (SeerrRequest) -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

/** The page's, or the one the rail made as it rested here (TvApp's WarmPlace). */
@Composable
internal fun requestsViewModel(session: UserSession): RequestsViewModel = viewModel { RequestsViewModel(session) }

/** Board "Android TV · Requests" (the rail's Requests place). */
@Composable
fun TvRequestsPlace(onSearch: () -> Unit) {
    val session = currentSession()
    val nav = LocalTvNav.current
    val vm = requestsViewModel(session)
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    // Kept, so the cards in view don't compose again each time a row of titles arrives.
    val actions = remember(vm, nav, onSearch) {
        TvRequestsActions(
            onSearch = onSearch,
            onTitle = { nav.openSeerr(it.mediaType, it.tmdbId, it.jellyfinItemId) },
            onRequest = { nav.openSeerr(it.mediaType, it.tmdbId, it.jellyfinItemId) },
            onMessageShown = vm::messageShown,
        )
    }
    TvRequestsScreen(state, actions, today = remember { LocalDate.now() })
}

/** A Seerr title opens its library page when it's on the server, else its Seerr page. */
fun TvNav.openSeerr(mediaType: String, tmdbId: Int, jellyfinItemId: String?) {
    val local = uuidOf(jellyfinItemId)
    go(if (local != null) TvRoute.Details(local) else TvRoute.SeerrTitle(mediaType, tmdbId))
}

/** OK never requests: a title opens on the server, or on its Seerr page, where it can be requested once seen. */
fun titleAction(title: SeerrTitle): TitleAction =
    if (title.status == "available" && title.jellyfinItemId != null) TitleAction.Open else TitleAction.Details


/**
 * The title and Search Seerr; the person's requests as wide cards with where each one is; then Discover's rows of
 * titles, 2:3 cards with their kind and status, the focused one wider with what OK does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvRequestsScreen(
    state: RequestsViewModel.State,
    actions: TvRequestsActions,
    today: LocalDate = LocalDate.now(),
    firstCard: FocusRequester = remember { FocusRequester() },
) {
    val list = rememberTvListState(480.bp)
    val arrivals = rememberTvArrivals()
    val glide = rememberRowGlide(list)
    val scope = rememberCoroutineScope()
    // Read only where the rows' names are drawn: the rows themselves don't compose again on each move.
    var activeRow by remember { mutableIntStateOf(0) }
    val mine = state.latest.orEmpty()
    val rows = remember(state.rows) { state.rows.filter { it.items?.isEmpty() != true } }
    // List items: 0 the header, 1 the person's requests (when there are any), then the rows.
    val rowBase = if (mine.isEmpty()) 1 else 2
    fun focusAt(index: Int) {
        scope.launch { glide.to(if (index <= rowBase) 0 else index) }
    }
    val cardRows = LocalBringIntoViewSpec.current
    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoFocusScroll) {
            LazyColumn(
                // The list itself starts past the rail, not just its content: Right from the rail only finds what starts to its right.
                Modifier.fillMaxSize().padding(start = RailInset).bringsIn(arrivals),
                state = list,
                contentPadding = PaddingValues(top = 72.bp, bottom = 300.bp),
                verticalArrangement = Arrangement.spacedBy(40.bp - CardRowRingRoom * 2),
            ) {
                item(key = "head") {
                    Row(Modifier.fillMaxWidth().padding(end = 96.bp, bottom = CardRowRingRoom), verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.bp)) {
                            SText(t("Requests"), size = 44.bsp, weight = 900, lineHeight = 1f, color = SeedyColors.White, maxLines = 1)
                            SText(t("From Seerr · ask for anything the server doesn’t have"), size = 19.bsp, color = SeedyColors.Text3, maxLines = 1)
                        }
                        SearchButton(actions.onSearch, Modifier.onFocusChanged { if (it.isFocused) focusAt(0) })
                    }
                }
                if (mine.isNotEmpty()) {
                    item(key = "mine") {
                        Column(Modifier.padding(top = CardRowRingRoom), verticalArrangement = Arrangement.spacedBy(16.bp - CardRowRingRoom)) {
                            SText(t("Your requests"), size = 24.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                            CompositionLocalProvider(LocalBringIntoViewSpec provides cardRows) {
                                LazyRow(
                                    Modifier.offset(x = -CardRowRingRoom).bringsIn(arrivals),
                                    state = rememberTvRowState(4),
                                    horizontalArrangement = Arrangement.spacedBy(24.bp),
                                    contentPadding = PaddingValues(start = CardRowRingRoom, end = 96.bp, top = CardRowRingRoom, bottom = CardRowRingRoom),
                                ) {
                                    items(mine, key = { "req:${it.requestId}" }) { r ->
                                        TvArrival(arrivals, RequestRoom) {
                                            RequestCard(r, today, { actions.onRequest(r) }, Modifier.onFocusChanged { if (it.isFocused) { activeRow = -1; focusAt(1) } })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                itemsIndexed(rows, key = { _, r -> "row:${r.kind.key}" }) { i, row ->
                    val index = rowBase + i
                    Column(Modifier.padding(top = CardRowRingRoom), verticalArrangement = Arrangement.spacedBy(16.bp - CardRowRingRoom)) {
                        RowName(if (row.kind == TitlesKind.Trending) t("Trending on Seerr") else t(row.kind.title)) { activeRow == i }
                        val items = row.items
                        val growth = rememberRowGrowth()
                        CompositionLocalProvider(LocalBringIntoViewSpec provides cardRows) {
                            LazyRow(
                                Modifier.offset(x = -CardRowRingRoom).bringsIn(arrivals),
                                state = rememberTvRowState(8),
                                horizontalArrangement = Arrangement.spacedBy(24.bp),
                                verticalAlignment = Alignment.Top,
                                contentPadding = PaddingValues(start = CardRowRingRoom, end = 96.bp, top = CardRowRingRoom, bottom = CardRowRingRoom),
                            ) {
                                if (items == null) {
                                    items(7) { TitleCardSkeleton() }
                                } else {
                                    itemsIndexed(items, key = { _, it -> "${it.mediaType}:${it.tmdbId}" }) { j, title ->
                                        val landing = i == 0 && j == 0
                                        TvArrival(arrivals, TitleRoom, first = landing) {
                                            TitleCard(
                                                title, row.kind.upcoming, titleAction(title), today = today,
                                                onClick = { actions.onTitle(title) },
                                                modifier = (if (landing) Modifier.focusRequester(firstCard) else Modifier)
                                                    .onFocusChanged { if (it.isFocused) { activeRow = i; focusAt(index) } },
                                                growth = growth, index = j,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        TvToast(state.message, actions.onMessageShown, start = RailInset)
    }
    val firstLoaded = rows.firstOrNull()?.items?.firstOrNull()
    FocusWhen(firstLoaded != null, firstCard)
}

/** A row's name, brighter while the remote is on the row. */
@Composable
private fun RowName(name: String, active: () -> Boolean) {
    SText(name, size = 24.bsp, weight = 800, color = if (active()) SeedyColors.White else SeedyColors.TextHero, maxLines = 1)
}

/** A [TitleCard]'s stand-in while its row loads: as tall, so the rows under it stay put. */
@Composable
fun TitleCardSkeleton() {
    Box(TitleRoom)
}

/** The board's 60 px "Search Seerr" button, translucent at rest, light when focused. */
@Composable
private fun SearchButton(onClick: () -> Unit, modifier: Modifier) {
    TvPressable(onClick, modifier) { focused ->
        val ink = if (focused) SeedyColors.InkInverse else SeedyColors.White
        Row(
            Modifier.focusScale(focused, 1.04f).height(60.bp).clip(RoundedCornerShape(17.bp))
                .background(if (focused) SeedyColors.Inverse else Color.White.copy(alpha = 0.1f)).padding(horizontal = 24.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.bp),
        ) {
            SIcon(WebIcons.Search, size = 24.bp, color = ink, stroke = 2.2f)
            SText(t("Search Seerr"), size = 20.bsp, weight = 700, color = ink, maxLines = 1)
        }
    }
}

/** Holds a [RequestCard]'s place until it's made: as tall as its poster, 14 px around it. */
private val RequestRoom = Modifier.size(500.bp, 136.bp).background(Color(0xFF161616), RoundedCornerShape(18.bp))

/** The board's 500 px request card: poster, title, what was asked and when, where it is (and its download bar). */
@Composable
private fun RequestCard(r: SeerrRequest, today: LocalDate, onClick: () -> Unit, modifier: Modifier) {
    TvPressable(onClick, modifier) { focused ->
        Box(Modifier.width(500.bp).focusRing(focused, radius = 18.bp).clip(RoundedCornerShape(18.bp)).background(Color(0xFF161616))) { RequestLines(r, today) }
    }
}

/** What a [RequestCard] shows. By itself: the ring coming and going doesn't compose it again. */
@Composable
private fun RequestLines(r: SeerrRequest, today: LocalDate) {
    val state = RequestFormat.state(r)
    Row(Modifier.padding(14.bp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.bp)) {
        Box(Modifier.size(72.bp, 108.bp).clip(RoundedCornerShape(10.bp)).background(SeedyColors.Surface2)) {
            Artwork(tmdbImage(r.posterPath, "w185"), Modifier.matchParentSize(), placeholder = SeedyColors.Surface2)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.bp)) {
            SText(r.title, size = 21.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
            SText(RequestFormat.line(r, everyone = false, today), size = 16.bsp, color = SeedyColors.Text3, maxLines = 1)
            val ink = toneColour(state.tone)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bp)) {
                Box(Modifier.size(9.bp).background(ink, CircleShape))
                SText(state.text, size = 16.bsp, weight = 700, color = ink, maxLines = 1)
            }
            state.fraction?.let { f ->
                Box(Modifier.fillMaxWidth().height(5.bp).clip(RoundedCornerShape(3.bp)).background(SeedyColors.Surface2)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(LocalAccent.current))
                }
            }
        }
    }
}

/** A Discover card at rest, and how much wider it is under the remote. */
private val TitleWidth = 196.bp
private val TitleGrowth = 28.bp
private const val TitleGrown = 224f / 196f

/**
 * The room under a poster for its lines. The card under the remote has a line more and a taller poster: with this much
 * (and a little of the gap under the row) it fits without the row growing, so the rows under it never move.
 */
private val TitleLines = 96.bp

/** Holds a [TitleCard]'s place until it's made: as large as it is at rest, its poster's place filled in. */
internal val TitleRoom = Modifier.size(TitleWidth, TitleWidth * 1.5f + 10.bp + TitleLines).drawBehind {
    drawRoundRect(SeedyColors.Surface, size = Size(size.width, size.width * 1.5f), cornerRadius = CornerRadius(16.bp.toPx()))
}

/**
 * The board's 2:3 Discover card (196 px, 224 px focused inside the ring): its kind, where it is with Seerr, the title
 * and its year and score (an upcoming one's date), and what OK does when it's focused.
 *
 * It always takes the same room and is drawn larger over it ([RowGrowth]): to the right, the cards after it moving over,
 * when its row's [growth] and its [index] there are given; else to both sides.
 */
@Composable
internal fun TitleCard(
    title: SeerrTitle,
    upcoming: Boolean,
    action: TitleAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    growth: RowGrowth? = null,
    index: Int = 0,
) {
    val row = growth ?: rememberRowGrowth()
    val card = rememberGrowingCard(row, index, grown = false)
    val side = if (growth == null) 0.5f else 0f
    val grows = modifier.onFocusChanged {
        if (it.isFocused != card.focused) {
            card.focused = it.isFocused
            row.grow(card, it.isFocused)
        }
    }
    TvPressable(onClick, grows) { focused ->
        Column(
            Modifier.width(TitleWidth).graphicsLayer { translationX = (TitleGrowth.toPx() * row.before(card)).roundToInt().toFloat() },
            verticalArrangement = Arrangement.spacedBy(10.bp),
        ) {
            Box(
                Modifier.graphicsLayer {
                    val scale = 1f + (TitleGrown - 1f) * card.size
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(side, 0f)
                }
                    .fillMaxWidth().aspectRatio(2f / 3f)
                    // Drawn that much larger: 4 and 5 px on screen.
                    .focusRing({ card.focused }, radius = 16.bp, gap = 4.bp / TitleGrown, ring = 5.bp / TitleGrown)
                    .clip(RoundedCornerShape(16.bp)).background(SeedyColors.Surface),
            ) { TitlePoster(title, upcoming) }
            Column(
                Modifier.heightIn(min = TitleLines).graphicsLayer {
                    translationX = (-side * TitleGrowth.toPx() * card.size).roundToInt().toFloat()
                    // The poster's height grows by half as much again as its width.
                    translationY = (1.5f * TitleGrowth.toPx() * card.size).roundToInt().toFloat()
                    // Under the larger poster, the lines have its width.
                }.then(if (focused && growth != null) Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(TitleWidth + TitleGrowth) else Modifier),
                verticalArrangement = Arrangement.spacedBy(3.bp),
            ) {
                SText(title.title, size = if (focused) 20.bsp else 18.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                val (meta, soon) = if (upcoming) RequestFormat.upcoming(title, today) else join(title.year, starRating(title.rating)) to false
                SText(meta, size = 16.bsp, color = if (soon) LocalAccent.current else SeedyColors.Text3, maxLines = 1)
                if (focused) {
                    val hint = when (action) {
                        TitleAction.Open -> t("OK to open")
                        TitleAction.Details -> t("OK for details")
                    }
                    SText(hint, size = 16.bsp, weight = 700, color = LocalAccent.current, maxLines = 1)
                }
            }
        }
    }
}

/** A [TitleCard]'s poster, its kind and where it is with Seerr. By itself: a move doesn't compose it again. */
@Composable
private fun BoxScope.TitlePoster(title: SeerrTitle, upcoming: Boolean) {
    val poster = tmdbImage(title.posterPath, "w342")
    if (poster == null) {
        SText(
            title.title, Modifier.align(Alignment.BottomStart).padding(start = 14.bp, end = 14.bp, bottom = 16.bp),
            size = 20.bsp, weight = 900, lineHeight = 0.95f, uppercase = true, color = SeedyColors.White, maxLines = 3,
        )
    } else {
        Artwork(poster, Modifier.matchParentSize())
    }
    val (label, bg) = when {
        upcoming -> t("Upcoming") to SeedyColors.TypeUpcoming
        title.mediaType == "tv" -> t("Series") to SeedyColors.TypeSeries
        else -> t("Movie") to SeedyColors.TypeMovie
    }
    SText(
        label, Modifier.padding(10.bp).clip(CircleShape).background(bg).padding(horizontal = 11.bp, vertical = 4.bp),
        size = 13.bsp, weight = 800, tracking = 0.1f, uppercase = true, color = SeedyColors.White, maxLines = 1,
    )
    val status = when (title.status) {
        "pending", "processing" -> t("Requested") to SeedyColors.Pending
        "partial" -> t("Partly on the server") to SeedyColors.Ok
        "available" -> t("On the server") to SeedyColors.Ok
        else -> null
    }
    if (status != null) {
        Row(
            Modifier.padding(start = 10.bp, top = 46.bp).clip(CircleShape).background(SeedyColors.Scrim).padding(horizontal = 10.bp, vertical = 4.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.bp),
        ) {
            Box(Modifier.size(7.bp).background(status.second, CircleShape))
            SText(status.first, size = 13.bsp, weight = 700, color = SeedyColors.Text, maxLines = 1)
        }
    }
}
