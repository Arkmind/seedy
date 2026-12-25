package io.github.arkmind.seedy.tv.details

import coil3.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import io.github.arkmind.seedy.tv.home.TvBackdropWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.arkmind.seedy.core.format.seasonEpisodeMeta
import androidx.compose.foundation.clickable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.arkmind.seedy.core.feature.DetailsViewModel
import io.github.arkmind.seedy.core.format.detailsChip
import io.github.arkmind.seedy.core.format.episodeNumber
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.isNewEpisode
import io.github.arkmind.seedy.core.format.isVirtual
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.nextToAirLine
import io.github.arkmind.seedy.core.format.playLabel
import io.github.arkmind.seedy.core.format.progress
import io.github.arkmind.seedy.core.format.rating
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.runtime
import io.github.arkmind.seedy.core.format.score
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.format.year
import io.github.arkmind.seedy.core.format.yearRange
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.tv.browse.TvGridCard
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusScale
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.components.CardProgress
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalDate
import java.util.UUID

/** What the TV details page does; the route wires these to the view model and navigation. */
class TvDetailsActions(
    val onPlay: () -> Unit = {},
    val onEpisode: (BaseItemDto) -> Unit = {},
    val onOpen: (BaseItemDto) -> Unit = {},
    val onTrailer: () -> Unit = {},
    val onPlayed: () -> Unit = {},
    val onFavorite: () -> Unit = {},
    /** A movie or show: on or off the watchlist (null: this server has no watchlists). */
    val onWatchlist: (() -> Unit)? = null,
    val watchlisted: Boolean = false,
    val onShuffle: () -> Unit = {},
    /** A movie or episode in progress, from the beginning. */
    val onStartOver: () -> Unit = {},
    val onSeason: (UUID) -> Unit = {},
    val onRequest: (List<Int>) -> Unit = {},
    /** Downloads: the Download button and the episodes' marks (null: none here); offline, what's saved. */
    val saved: io.github.arkmind.seedy.tv.offline.TvSavedUi? = null,
)

/**
 * Board "Android TV · Series details": the backdrop across the screen, the title and its facts, Resume, Episodes,
 * Trailer, Request and the heart, as on the board; the progress; the seasons as tabs (missing ones dashed)
 * and the open season's episodes. Movies show "More like this" there; collections and people their titles.
 */
@Composable
fun TvDetailsScreen(state: DetailsViewModel.State, actions: TvDetailsActions, canRequest: Boolean, playFocus: FocusRequester = remember { FocusRequester() }, today: LocalDate = remember { LocalDate.now() }) {
    TvDetailsPage(state, actions, canRequest, playFocus, today, remember { Turns() })
}

/**
 * The page, made a piece a frame ([turns]): the title at once, then the backdrop, the facts, the buttons and the rows
 * below, from the top down. What the server adds later comes the same way.
 */
@Composable
internal fun TvDetailsPage(state: DetailsViewModel.State, actions: TvDetailsActions, canRequest: Boolean, playFocus: FocusRequester, today: LocalDate, turns: Turns) {
    val item = state.item
    val viewer = LocalViewer.current
    val episodesFocus = remember { FocusRequester() }
    val episodesList = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isSeries = item?.type == BaseItemKind.SERIES
    val cards = when (item?.type) {
        BaseItemKind.SERIES -> state.shownEpisodes
        BaseItemKind.BOX_SET, BaseItemKind.PLAYLIST, BaseItemKind.FOLDER, BaseItemKind.COLLECTION_FOLDER, BaseItemKind.PERSON -> state.children
        else -> state.similar
    }.orEmpty()
    // Another season's episodes are made as they come in, too.
    val cardsOf: Any? = if (isSeries) state.episodesFor else item?.id
    val seasonsMade = remember { Made() }
    val cardsMade = remember { Made() }
    val seasonsReady = { seasonsMade.whole(Unit) }
    val cardsReady = { cards.isNotEmpty() && cardsMade.whole(cardsOf) }
    // The remote is on the page from its first frame, before Play is there.
    val landing = remember { FocusRequester() }
    var landed by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        turns.Piece {
            val art = item?.let { viewer.images?.backdrop(it, 1920) } ?: state.children?.firstNotNullOfOrNull { viewer.images?.backdrop(it, 1920) }
            if (art != null && item?.type != BaseItemKind.PERSON && viewer.backdrops) {
                // Home's smaller one of the same picture meanwhile, when the title was opened from there.
                val context = LocalContext.current
                val small = item?.let { viewer.images?.backdrop(it, TvBackdropWidth) }
                val request = remember(art, small) { ImageRequest.Builder(context).data(art).placeholderMemoryCacheKey(small).build() }
                AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        TvHeroShade()
        val upNext = state.shownEpisodes.orEmpty().indexOfFirst { it.id == state.target?.item?.id }.coerceAtLeast(0)
        Box(Modifier.downWaits(if (isSeries) seasonsReady else cardsReady)) {
            if (!landed) LandingSpot(landing, onPlay = actions.onPlay, onLeft = { landed = true })
            if (item != null) {
                Hero(state, item, actions, canRequest, playFocus, today, turns, onEpisodes = {
                    // Episodes: the remote goes to the episode to watch next.
                    scope.launch {
                        episodesList.scrollToItem((upNext - 1).coerceAtLeast(0))
                        episodesFocus.focusSoon()
                    }
                })
            }
        }
        if (item == null) {
            if (!state.loading) {
                SText(
                    if (state.missing) t("This title isn't here") else t("Couldn't load this title"),
                    Modifier.padding(start = 96.bp, top = 96.bp), size = 48.bsp, weight = 900, color = SeedyColors.White,
                )
            }
            return@Box
        }
        Column(Modifier.padding(start = 96.bp, top = 628.bp), verticalArrangement = Arrangement.spacedBy(26.bp)) {
            turns.Piece {
                if (isSeries) {
                    Seasons(state, actions, seasonsMade, turns, Modifier.downWaits(cardsReady))
                    // After the tabs: without them the row would be higher up.
                    EpisodeRow(if (seasonsReady() || state.tabs.isEmpty()) cards else emptyList(), cardsOf, actions, cardsMade, turns, episodesFocus, episodesList, upNext, today)
                } else if (cards.isNotEmpty()) turns.Piece {
                    val title = when (item.type) {
                        BaseItemKind.PERSON -> t("Filmography")
                        BaseItemKind.BOX_SET, BaseItemKind.PLAYLIST, BaseItemKind.FOLDER, BaseItemKind.COLLECTION_FOLDER -> t("In this collection")
                        else -> t("More like this")
                    }
                    CardRow(title, cards, cardsOf, actions.onOpen, cardsMade, turns, episodesFocus)
                }
            }
        }
    }
    val ready by rememberUpdatedState(cardsReady)
    LaunchedEffect(item?.type) {
        if (landed) return@LaunchedEffect
        launch { landing.focusSoon() }
        val type = item?.type ?: return@LaunchedEffect
        // A person's page has no buttons: the remote goes to their first title.
        if (type == BaseItemKind.PERSON) snapshotFlow { ready() }.first { it }
        val first = if (type == BaseItemKind.PERSON) episodesFocus else playFocus
        // (Two seconds of frames at most: Play is a few away.)
        repeat(120) {
            withFrameNanos { }
            if (landed || runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
}

/**
 * Holds the remote, unseen, until Play is there, and stands in for it: OK plays, and no other key gets to the page this
 * one comes in over. [onLeft]: the remote has gone on to Play, or to a panel.
 */
@Composable
private fun LandingSpot(spot: FocusRequester, onPlay: () -> Unit, onLeft: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    Box(
        Modifier.padding(start = 96.bp, top = 500.bp).size(1.bp)
            .onFocusChanged { if (it.isFocused) held = true else if (held) onLeft() }
            .onKeyEvent { it.type == KeyEventType.KeyDown && (it.key == Key.DirectionLeft || it.key == Key.DirectionRight || it.key == Key.DirectionUp) }
            .focusRequester(spot).clickable(interactionSource = null, indication = null, onClick = onPlay),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hero(
    state: DetailsViewModel.State,
    item: BaseItemDto,
    actions: TvDetailsActions,
    canRequest: Boolean,
    playFocus: FocusRequester,
    today: LocalDate,
    turns: Turns,
    onEpisodes: () -> Unit,
) {
    val accent = LocalAccent.current
    val isSeries = item.type == BaseItemKind.SERIES
    val isList = item.type == BaseItemKind.BOX_SET || item.type == BaseItemKind.PLAYLIST || item.type == BaseItemKind.FOLDER
    val gaps = state.gaps
    Column(Modifier.padding(start = 96.bp, top = 96.bp).width(1240.bp), verticalArrangement = Arrangement.spacedBy(20.bp)) {
        val name = item.name.orEmpty()
        SText(name, size = tvHeroTitleSize(name), weight = 900, lineHeight = 0.9f, tracking = -0.02f, color = SeedyColors.White, uppercase = true, maxLines = 2)
        turns.Piece {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(18.bp), verticalArrangement = Arrangement.spacedBy(8.bp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (item.type != BaseItemKind.PERSON) detailsChip(item, today)?.let { WatchedChip(it) }
                val first = if (isSeries) item.yearRange else item.year?.toString()
                if (!first.isNullOrEmpty()) SText(first, size = 21.bsp, weight = 500, color = SeedyColors.TextHero)
                if (item.rating.isNotEmpty()) {
                    SText(item.rating, Modifier.border(2.bp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(7.bp)).padding(horizontal = 12.bp, vertical = 2.bp), size = 16.bsp, weight = 700, color = SeedyColors.TextHero)
                }
                val count = when {
                    isSeries -> state.seasonsLabel
                    isList || item.type == BaseItemKind.PERSON -> state.children?.size?.let { tn(it, "{n} title", "{n} titles") }.orEmpty()
                    else -> item.runtime
                }
                if (count.isNotEmpty()) SText(count, size = 21.bsp, weight = 500, color = SeedyColors.TextHero)
                item.score?.let { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bp)) {
                        SIcon(WebIcons.Star, size = 20.bp, color = accent)
                        SText(s, size = 21.bsp, weight = 500, color = SeedyColors.TextHero)
                    }
                }
                val genres = item.genres.orEmpty().take(3)
                if (genres.isNotEmpty()) SText(genres.joinToString(" · "), size = 21.bsp, weight = 500, color = SeedyColors.TextHero)
            }
        }
        turns.Piece {
            if (state.badges.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.bp)) {
                    for (b in state.badges) {
                        SText(b, Modifier.border(2.bp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(9.bp)).padding(horizontal = 14.bp, vertical = 5.bp), size = 16.bsp, weight = 700, color = SeedyColors.Text)
                    }
                }
            } else if (!state.badgesKnown && (isSeries || item.type == BaseItemKind.MOVIE || item.type == BaseItemKind.EPISODE)) {
                // Their place, so the text and the buttons below don't move down when they come.
                Row(horizontalArrangement = Arrangement.spacedBy(12.bp)) {
                    repeat(2) { SText("1080p", Modifier.background(SeedyColors.Surface, RoundedCornerShape(9.bp)).padding(horizontal = 14.bp, vertical = 5.bp).alpha(0f), size = 16.bsp, weight = 700) }
                }
            }
            item.overview?.takeIf { it.isNotBlank() }?.let { SText(it, Modifier.width(940.bp), size = 22.bsp, lineHeight = 1.5f, color = SeedyColors.TextHero, maxLines = 3) }
        }
        if (item.type != BaseItemKind.PERSON) turns.Piece {
            Row(Modifier.padding(top = 10.bp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.bp)) {
                val target = state.target?.item
                val played = item.userData?.played == true
                val label = when {
                    state.again -> t("Play again")
                    target != null -> playLabel(target)
                    !isSeries && item.inProgress -> t("Resume")
                    else -> t("Play")
                }
                HeroButton(label, if (state.again) WebIcons.Restart else WebIcons.Play, actions.onPlay, Modifier.focusRequester(playFocus), primary = true)
                turns.Piece {
                    if (!isSeries && !isList && !played && item.inProgress) HeroButton(t("Start over"), WebIcons.Restart, actions.onStartOver)
                    if (isSeries) HeroButton(t("Episodes"), AppIcons.Episodes, onEpisodes)
                }
                // The rest comes with the server's title, from left to right: Trailer and Download would come in between.
                if (!state.whole) return@Row
                turns.Piece { if (state.hasTrailer && actions.saved?.offline != true) HeroButton(t("Trailer"), WebIcons.Trailer, actions.onTrailer) }
                turns.Piece { actions.saved?.let { s -> HeroButton(s.label, s.icon, s.onClick) } }
                if (isSeries && canRequest) turns.Piece {
                    if (gaps.open.isNotEmpty()) HeroButton(tn(gaps.open.size, "Request {n} season", "Request {n} seasons"), WebIcons.Request, { actions.onRequest(emptyList()) })
                }
                turns.Piece {
                    // The bookmark, Watched and the heart (as the web's Movie details · watched board): an outline while off, light once on.
                    if (actions.onWatchlist != null && (item.type == BaseItemKind.MOVIE || isSeries)) {
                        HeroButton(null, if (actions.watchlisted) AppIcons.BookmarkFilled else WebIcons.Bookmark, actions.onWatchlist, on = actions.watchlisted)
                    }
                    HeroButton(null, WebIcons.Check, actions.onPlayed, on = played)
                    val fav = item.userData?.isFavorite == true
                    HeroButton(null, if (fav) AppIcons.HeartFilled else WebIcons.Heart, actions.onFavorite, on = fav)
                }
            }
            Progress(state, item, canRequest)
            actions.saved?.note?.let { SText(it, size = 18.bsp, color = SeedyColors.Text2, maxLines = 1) }
        }
    }
}

/** The hero's shading over the backdrop: dark on the text's side, fading in towards the rows below. */
@Composable
internal fun BoxScope.TvHeroShade() {
    Box(
        Modifier.fillMaxSize().background(
            Brush.horizontalGradient(0f to SeedyColors.Bg, 0.32f to SeedyColors.Bg.copy(alpha = 0.92f), 0.62f to SeedyColors.Bg.copy(alpha = 0.4f), 1f to SeedyColors.Bg.copy(alpha = 0.1f)),
        ),
    )
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(520.bp)
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.6f to SeedyColors.Bg, 1f to SeedyColors.Bg)),
    )
}

/** 92 px, smaller (down to 60) so the title fits its 1240 px on one line (Noto Sans Black capitals run about 0.72 em). */
internal fun tvHeroTitleSize(title: String): TextUnit {
    val fit = 1240f / (title.length.coerceAtLeast(4) * 0.72f)
    return (fit.coerceIn(60f, 92f) / 2f).sp
}

/**
 * The board's 66 px hero buttons: translucent, the main one light; light with the white ring when focused. A toggle
 * ([on] not null) is a glass outline while off and light while on.
 */
@Composable
private fun HeroButton(label: String?, icon: IconDef, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, on: Boolean? = null) {
    TvPressable(onClick, modifier.then(if (on != null) Modifier.semantics { selected = on } else Modifier)) { focused ->
        val light = primary || focused || on == true
        val shape = RoundedCornerShape(19.bp)
        Row(
            Modifier.focusScale(focused, 1.04f).focusRing(focused, radius = 19.bp, gap = 5.bp, ring = 5.bp).height(66.bp).clip(shape)
                .background(if (light) SeedyColors.Inverse else if (on == false) SeedyColors.Bg.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.14f))
                .then(if (on == false && !focused) Modifier.border(3.bp, Color.White.copy(alpha = 0.45f), shape) else Modifier)
                .padding(horizontal = if (primary && label != null) 34.bp else 26.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.bp),
        ) {
            val ink = if (light) SeedyColors.InkInverse else SeedyColors.White
            SIcon(icon, size = 26.bp, color = ink, stroke = if (icon.stroke <= 0f) 0f else if (on == true && icon == WebIcons.Check) 2.6f else 2.2f)
            if (label != null) SText(label, size = 22.bsp, weight = if (primary) 800 else 700, color = ink, maxLines = 1)
        }
    }
}

@Composable
private fun Progress(state: DetailsViewModel.State, item: BaseItemDto, canRequest: Boolean) {
    val target = state.target
    val (fraction, text) = when {
        target != null && target.resume -> target.item.progress to t("{time} of {name}", "time" to timeLeft(target.item.remainingSeconds), "name" to target.item.name.orEmpty())
        item.type != BaseItemKind.SERIES && item.inProgress -> item.progress to timeLeft(item.remainingSeconds)
        else -> null to null
    }
    val gaps = if (canRequest) state.gaps.line.takeIf { it.isNotEmpty() } else null
    val next = state.nextToAir?.takeIf { state.again }?.let { nextToAirLine(it) }
    if (fraction == null && gaps == null && next == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
        if (fraction != null) {
            Box(Modifier.width(280.bp).height(6.bp).clip(RoundedCornerShape(4.bp)).background(Color.White.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(SeedyColors.White))
            }
        }
        SText(join(text, next, gaps), size = 18.bsp, color = SeedyColors.Text2, maxLines = 1)
    }
}

/** Tabs and cards in view when their row comes in: the others are made as the remote gets near them. */
private const val TabsInView = 12
private const val CardsInView = 5

/** The seasons, as tabs: four a turn. */
@Composable
private fun Seasons(state: DetailsViewModel.State, actions: TvDetailsActions, made: Made, turns: Turns, modifier: Modifier) {
    // The actions come anew with each answer of the server's; what the tabs need of them doesn't, so they stay as they are.
    val onSeason = actions.onSeason
    val onRequest = actions.onRequest
    val inView = minOf(state.tabs.size, TabsInView)
    LaunchedEffect(inView) { made.make(Unit, inView, 4, turns) }
    val tabs = if (made.whole(Unit)) state.tabs else state.tabs.take(made.of(Unit))
    // 10 px of room around tabs and cards keeps the focus ring inside their rows (they clip). Coming down from the
    // buttons lands on the open season's tab; OK on another opens it.
    val currentTab = remember { FocusRequester() }
    LazyRow(
        modifier.offset(x = (-10).bp, y = (-10).bp).fillMaxWidth()
            .focusProperties { onEnter = { currentTab.requestFocus() } }.focusGroup(),
        contentPadding = PaddingValues(start = 10.bp, end = 96.bp, top = 10.bp, bottom = 10.bp),
        horizontalArrangement = Arrangement.spacedBy(14.bp),
    ) {
        itemsIndexed(tabs, key = { _, tab -> tab.key }) { _, tab ->
            when (tab) {
                is DetailsViewModel.SeasonTab.OnServer -> SeasonTab(
                    tab.season.name.orEmpty(), null, tab.season.id == state.selected, missing = false, onClick = { onSeason(tab.season.id) },
                    watched = tab.season.userData?.played == true,
                    modifier = if (tab.season.id == state.selected) Modifier.focusRequester(currentTab) else Modifier,
                )
                is DetailsViewModel.SeasonTab.Missing -> SeasonTab(
                    tab.season.name, if (tab.season.requested) t("Requested") else tab.season.year?.toString() ?: t("Not on the server"),
                    current = false, missing = true, onClick = { if (!tab.season.requested) onRequest(listOf(tab.season.n)) },
                )
            }
        }
    }
}

/** The open season's episodes ([of]: which one's). [start]: the one to watch next. */
@Composable
private fun EpisodeRow(
    eps: List<BaseItemDto>,
    of: Any?,
    actions: TvDetailsActions,
    made: Made,
    turns: Turns,
    focus: FocusRequester,
    list: LazyListState,
    start: Int,
    today: LocalDate,
) {
    val onEpisode = actions.onEpisode
    val saved = actions.saved
    // As on the web, the row starts near the episode to watch next when it's further than the fifth.
    LaunchedEffect(of) { if (start >= 5) list.scrollToItem(start - 1) }
    val inView = minOf(eps.size, CardsInView)
    LaunchedEffect(of, inView) { made.make(of, inView, 1, turns) }
    LazyRow(
        Modifier.offset(x = (-10).bp, y = (-30).bp).fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(start = 10.bp, end = 96.bp, top = 10.bp, bottom = 10.bp),
        horizontalArrangement = Arrangement.spacedBy(32.bp),
    ) {
        itemsIndexed(eps, key = { _, it -> it.id }) { i, ep ->
            CardInTurn(made, of, i, list, radius = 18.bp) {
                EpisodeCard(ep, today, { onEpisode(ep) }, if (i == start) Modifier.focusRequester(focus) else Modifier, saved?.episode?.invoke(ep), saved?.offline == true)
            }
        }
    }
}

/** A row's card once it's made; till then the ground its picture comes on, which the remote doesn't find. */
@Composable
private fun CardInTurn(made: Made, of: Any?, i: Int, list: LazyListState, radius: Dp, card: @Composable () -> Unit) {
    val turn by remember(made, of, i, list) { derivedStateOf { made.whole(of) || i - list.firstVisibleItemIndex in 0 until made.of(of) } }
    // Once there it stays, wherever the row is scrolled.
    val here = remember(of) { booleanArrayOf(false) }
    if (turn) here[0] = true
    if (here[0]) card() else Box(Modifier.width(372.bp).aspectRatio(16f / 9f).clip(RoundedCornerShape(radius)).background(SeedyColors.Surface))
}

private val DetailsViewModel.SeasonTab.key: String
    get() = when (this) {
        is DetailsViewModel.SeasonTab.OnServer -> season.id.toString()
        is DetailsViewModel.SeasonTab.Missing -> "missing:${season.n}"
    }

/** A season tab (a check once it's watched); a missing season's is dashed, with its year or "Not on the server". */
@Composable
private fun SeasonTab(label: String, note: String?, current: Boolean, missing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, watched: Boolean = false) {
    TvPressable(onClick, modifier) { focused ->
        val shape = RoundedCornerShape(16.bp)
        Row(
            Modifier.focusScale(focused, 1.04f).focusRing(focused, radius = 16.bp, gap = 4.bp, ring = 4.bp).height(52.bp).clip(shape)
                .background(
                    when {
                        focused -> SeedyColors.Inverse
                        current -> Color.White.copy(alpha = 0.2f)
                        missing -> Color.Transparent
                        else -> Color.White.copy(alpha = 0.07f)
                    },
                )
                .then(if (missing && !focused) Modifier.dashed(3.bp, 16.bp, SeedyColors.Stroke) else Modifier)
                // The board keeps the note's 10 px gap even when there's no note.
                .padding(start = if (missing) 25.bp else 22.bp, end = if (missing) 25.bp else if (note == null) 32.bp else 22.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.bp),
        ) {
            val ink = when {
                focused -> SeedyColors.InkInverse
                missing -> SeedyColors.Text3
                else -> SeedyColors.White
            }
            if (watched) SIcon(WebIcons.Check, size = 18.bp, color = ink, stroke = 3f)
            SText(label, size = 20.bsp, weight = if (current || focused) 800 else 600, color = ink, maxLines = 1)
            if (note != null) SText(note, size = 16.bsp, weight = 600, color = if (focused) Color(0xFF5A5A5A) else SeedyColors.Text3, maxLines = 1)
        }
    }
}

/** "✓ Watched 2 Nov", "✓ 9 of 18 watched", "✓ Up to date": the rating badge's outline with a check. */
@Composable
private fun WatchedChip(text: String) {
    Row(
        Modifier.border(2.bp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(7.bp)).padding(start = 9.bp, end = 12.bp, top = 2.bp, bottom = 2.bp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.bp),
    ) {
        SIcon(WebIcons.Check, size = 18.bp, color = SeedyColors.Text, stroke = 3f)
        SText(text, size = 16.bsp, weight = 700, color = SeedyColors.Text, maxLines = 1)
    }
}

/** A dashed outline drawn inside the bounds (CSS `border: 3px dashed`). */
private fun Modifier.dashed(width: Dp, radius: Dp, color: Color): Modifier = this.drawBehind {
    val w = width.toPx()
    drawRoundRect(
        color, topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(radius.toPx() - w / 2), style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 3, w * 2))),
    )
}

/** An episode: its picture (Watched or New, progress), "2 · The Pass" and "52 min · 34 min left". */
@Composable
private fun EpisodeCard(
    ep: BaseItemDto,
    today: LocalDate,
    onPlay: () -> Unit,
    modifier: Modifier,
    /** Its download: the state and how far it got. */
    download: Pair<OfflineState, Float>? = null,
    offline: Boolean = false,
) {
    val viewer = LocalViewer.current
    val accent = LocalAccent.current
    val upcoming = ep.isVirtual
    // Offline, only what's on this TV plays: the rest is faded.
    TvPressable(onPlay, modifier.width(372.bp).alpha(io.github.arkmind.seedy.tv.offline.offlineAlpha(download, offline))) { focused ->
        Column(verticalArrangement = Arrangement.spacedBy(12.bp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).focusRing(focused, radius = 18.bp, gap = 4.bp, ring = 5.bp).clip(RoundedCornerShape(18.bp)).background(SeedyColors.Surface)) {
                Artwork(viewer.images?.landscape(ep, 640, viewer.episodeImages), Modifier.matchParentSize().alpha(if (upcoming) 0.35f else 1f))
                if (ep.inProgress) CardProgress(ep.progress, side = 14.bp, bottom = 14.bp, height = 6.bp)
                val badge = when {
                    ep.userData?.played == true -> t("Watched") to SeedyColors.Text
                    ep.isNewEpisode && !upcoming -> t("New") to accent
                    else -> null
                }
                if (badge != null) {
                    SText(
                        badge.first, Modifier.padding(14.bp).clip(RoundedCornerShape(10.bp)).background(SeedyColors.Bg.copy(alpha = 0.85f)).padding(horizontal = 12.bp, vertical = 4.bp),
                        size = 16.bsp, weight = 700, color = badge.second,
                    )
                }
                if (download != null) io.github.arkmind.seedy.tv.offline.TvSavedMark(download.first, download.second, Modifier.align(Alignment.TopEnd).padding(14.bp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.bp)) {
                SText(join(ep.episodeNumber, ep.name), size = 20.bsp, weight = 700, color = if (upcoming) SeedyColors.Text2 else SeedyColors.White, maxLines = 1)
                SText(seasonEpisodeMeta(ep, today, showWatched = true), size = 16.bsp, color = SeedyColors.Text3, maxLines = 1)
            }
        }
    }
}

/** A row of titles under its name, [of] this page's. */
@Composable
private fun CardRow(title: String, items: List<BaseItemDto>, of: Any?, onOpen: (BaseItemDto) -> Unit, made: Made, turns: Turns, focus: FocusRequester) {
    val list = rememberLazyListState()
    val inView = minOf(items.size, CardsInView)
    LaunchedEffect(of, inView) { made.make(of, inView, 1, turns) }
    SText(title, size = 24.bsp, weight = 800, color = SeedyColors.White)
    LazyRow(
        Modifier.offset(x = (-10).bp, y = (-10).bp).fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(start = 10.bp, end = 96.bp, top = 10.bp, bottom = 10.bp),
        horizontalArrangement = Arrangement.spacedBy(32.bp),
    ) {
        itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
            CardInTurn(made, of, i, list, radius = 16.bp) {
                TvGridCard(item, { onOpen(item) }, Modifier.width(372.bp).then(if (i == 0) Modifier.focusRequester(focus) else Modifier))
            }
        }
    }
}
