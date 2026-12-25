package io.github.arkmind.seedy.tv.library

import io.github.arkmind.seedy.core.session.UserSession
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.browse.Filters
import io.github.arkmind.seedy.core.browse.Flag
import io.github.arkmind.seedy.core.browse.LibraryTab
import io.github.arkmind.seedy.core.browse.Letters
import io.github.arkmind.seedy.core.browse.Sort
import io.github.arkmind.seedy.core.browse.letterOf
import io.github.arkmind.seedy.core.feature.LibraryViewModel
import io.github.arkmind.seedy.core.format.libraryMetaLong
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.tv.browse.TvArrival
import io.github.arkmind.seedy.tv.browse.TvArrivals
import io.github.arkmind.seedy.tv.parts.FocusWhen
import io.github.arkmind.seedy.tv.browse.TvCardSkeleton
import io.github.arkmind.seedy.tv.browse.TvChoice
import io.github.arkmind.seedy.tv.browse.TvGridCard
import io.github.arkmind.seedy.tv.browse.TvMessage
import io.github.arkmind.seedy.tv.browse.TvPanelLabel
import io.github.arkmind.seedy.tv.browse.TvSidePanel
import io.github.arkmind.seedy.tv.browse.TvTab
import io.github.arkmind.seedy.tv.browse.TvToolButton
import io.github.arkmind.seedy.tv.browse.bringsIn
import io.github.arkmind.seedy.tv.browse.inTurn
import io.github.arkmind.seedy.tv.browse.rememberTvArrivals
import io.github.arkmind.seedy.tv.browse.rememberTvCardRoom
import io.github.arkmind.seedy.tv.browse.rememberTvGridState
import io.github.arkmind.seedy.tv.browse.rememberTvListState
import io.github.arkmind.seedy.tv.browse.rememberTvRowState
import io.github.arkmind.seedy.tv.browse.rememberTvSpots
import io.github.arkmind.seedy.tv.parts.maybeFocus
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.parts.holdsRemote
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import org.jellyfin.sdk.model.api.BaseItemDto
import java.util.UUID

/** The page's, or the one the rail made as it rested here (TvApp's WarmPlace). */
@Composable
internal fun libraryViewModel(session: UserSession, id: UUID, known: BaseItemDto?): LibraryViewModel = viewModel(key = "library:$id") { LibraryViewModel(session, id, known) }

/** Board "Android TV · Movies library": one library's grid (also the rail's Movies and Shows). */
@Composable
fun TvLibraryRoute(id: UUID, known: BaseItemDto? = null) {
    val session = currentSession()
    val nav = LocalTvNav.current
    val vm = libraryViewModel(session, id, known)
    LaunchedEffect(vm) { vm.opened() }
    val state by vm.state.collectAsStateWithLifecycle()
    var panel by remember { mutableStateOf<String?>(null) }
    var jumpTo by remember { mutableStateOf<Int?>(null) }
    Box(Modifier.fillMaxSize()) {
        // Kept, so the cards in view don't compose again each time a page of titles arrives.
        val actions = remember(vm, nav) {
            TvLibraryActions(
                onSort = { panel = "sort" },
                onFilters = { vm.loadOptions(); panel = "filters" },
                onShuffle = { vm.shuffle(nav::play) },
                onTab = vm::setTab,
                onOpen = nav::open,
                onGenre = vm::openGenre,
                onMore = { vm.loadMore() },
                onLetter = { letter -> vm.jump(letter) { jumpTo = it } },
            )
        }
        TvLibraryScreen(
            state,
            actions,
            jumpTo = jumpTo,
            onJumped = { jumpTo = null },
            panel = panel,
        )
        when (panel) {
            "sort" -> TvSortPanel(state.sort, state.descending, onPick = { s, d -> vm.setSort(s, d); panel = null }, onDismiss = { panel = null })
            "filters" -> TvFilterPanel(state, onChange = vm::setFilters, onDismiss = { panel = null })
        }
    }
}

class TvLibraryActions(
    val onSort: () -> Unit = {},
    val onFilters: () -> Unit = {},
    val onShuffle: () -> Unit = {},
    val onTab: (LibraryTab) -> Unit = {},
    val onOpen: (BaseItemDto) -> Unit = {},
    val onGenre: (String) -> Unit = {},
    val onMore: () -> Unit = {},
    val onLetter: (Char) -> Unit = {},
)

/** "4K and Thriller", "4K, HD and Thriller". */
fun andList(parts: List<String>): String =
    if (parts.size <= 1) parts.joinToString("") else t("{list} and {last}", "list" to parts.dropLast(1).joinToString(", "), "last" to parts.last())

/**
 * The library's name and size, Sort, Filters and Shuffle; its views and what the filters keep; five cards a row with
 * the A–Z rail at the right (OK on a letter jumps there, in title order). When the open [panel] ("sort", "filters")
 * closes, the remote comes back to its button.
 */
@Composable
fun TvLibraryScreen(
    state: LibraryViewModel.State,
    actions: TvLibraryActions,
    jumpTo: Int? = null,
    onJumped: () -> Unit = {},
    grid: LazyGridState = rememberTvGridState(),
    initialFocus: Int = 0,
    panel: String? = null,
) {
    // The card the remote was on comes back with it (from a title's page).
    val spots = rememberTvSpots(first = initialFocus)
    val arrivals = rememberTvArrivals()
    val room = rememberTvCardRoom()
    val sortButton = remember { FocusRequester() }
    val filtersButton = remember { FocusRequester() }
    var opened by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(panel) {
        val closed = opened
        opened = panel
        if (panel == null) when (closed) {
            "sort" -> sortButton.focusSoon()
            "filters" -> filtersButton.focusSoon()
        }
    }
    // Six rows ahead: the next titles are there before a held Down gets to them.
    LaunchedEffect(grid, state.items.size, state.isGrid) {
        if (state.isGrid) {
            snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > grid.layoutInfo.totalItemsCount - 30 }
                .collect { nearEnd -> if (nearEnd) actions.onMore() }
        }
    }
    LaunchedEffect(jumpTo) {
        val i = jumpTo ?: return@LaunchedEffect
        // First, so it's made as the grid gets there.
        spots.last = i
        grid.scrollToItem(i)
        spots.focusSoon()
        onJumped()
    }
    val titles = rememberUpdatedState(state.items)
    val current = remember(grid) { derivedStateOf { titles.value.getOrNull(grid.firstVisibleItemIndex)?.let(::letterOf) } }

    Column(
        Modifier.fillMaxSize().background(SeedyColors.Bg).padding(start = RailInset, top = 64.bp),
        verticalArrangement = Arrangement.spacedBy(26.bp),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 96.bp), verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.bp)) {
                SText(state.view?.name.orEmpty(), Modifier.alignByBaseline(), size = 44.bsp, weight = 900, lineHeight = 1f, color = SeedyColors.White, maxLines = 1)
                state.total?.let { SText(tn(it, "{n} title", "{n} titles"), Modifier.alignByBaseline(), size = 19.bsp, weight = 600, color = SeedyColors.Text3) }
            }
            if (state.isGrid && state.view != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.bp)) {
                    TvToolButton(WebIcons.Sort, t(state.sort.label), actions.onSort, Modifier.focusRequester(sortButton))
                    if (state.tab != LibraryTab.Collections) TvToolButton(WebIcons.Filters, t("Filters"), actions.onFilters, Modifier.focusRequester(filtersButton), badge = state.filters.count)
                    TvToolButton(WebIcons.Shuffle, t("Shuffle"), actions.onShuffle)
                }
            }
        }
        if (state.view != null) {
            Row(Modifier.fillMaxWidth().padding(end = 96.bp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.bp)) {
                    for ((tab, label) in state.tabs) TvTab(t(label), tab == state.tab, { actions.onTab(tab) })
                }
                if (state.filters.count > 0) SText(t("Filtered by {filters}", "filters" to andList(state.filters.labels)), size = 17.bsp, color = SeedyColors.Text3, maxLines = 1)
            }
        }
        when {
            state.error -> TvMessage(
                t("Couldn't open this library"), t("The server didn’t answer. Check your connection and try again."),
                // Without the library there are no tabs either.
                if (state.view == null) Modifier.fillMaxWidth().holdsRemote() else Modifier,
            )
            state.tab == LibraryTab.Suggestions -> Suggestions(state, actions)
            state.tab == LibraryTab.Genres -> Genres(state, actions)
            state.items.isEmpty() && !state.loading -> TvMessage(
                if (state.filters.count > 0) t("Nothing matches these filters") else t("{name} is empty", "name" to state.view?.name.orEmpty()),
                if (state.filters.count > 0) t("Try removing a filter or two.") else t("Once the server finds media in this library it will show up here."),
            )
            // 10 px of room around the cards keeps the focused card's ring inside the grid (it clips): the grid starts
            // 10 px up and left of the board's and pads its cards back into place.
            else -> Row(Modifier.fillMaxWidth().weight(1f).offset(x = (-10).bp, y = (-10).bp).padding(end = 54.bp), horizontalArrangement = Arrangement.spacedBy(14.bp)) {
                // By itself, so the rest of the state changing leaves the grid alone.
                val cards = state.items
                LazyVerticalGrid(
                    GridCells.Fixed(5),
                    Modifier.weight(1f).fillMaxHeight().bringsIn(arrivals),
                    state = grid,
                    contentPadding = PaddingValues(start = 10.bp, end = 10.bp, top = 16.bp, bottom = 120.bp),
                    horizontalArrangement = Arrangement.spacedBy(28.bp),
                    verticalArrangement = Arrangement.spacedBy(26.bp),
                ) {
                    if (cards.isEmpty()) {
                        items(10) { TvCardSkeleton(room) }
                    } else {
                        itemsIndexed(cards, key = { _, it -> it.id }) { i, latest ->
                            val item = arrivals.inTurn(latest)
                            val meta = item.libraryMetaLong
                            TvArrival(arrivals, room.of(meta), first = spots.lands(i)) {
                                TvGridCard(item, { actions.onOpen(item) }, Modifier.focusRequester(spots.at(i)), meta, onFocus = { spots.last = i })
                            }
                        }
                    }
                }
                if (state.itemsTotal > 1 && state.items.isNotEmpty()) LetterRail(current, arrivals, actions.onLetter)
            }
        }
    }
    val ready = state.items.isNotEmpty() && jumpTo == null
    LaunchedEffect(ready) { if (ready) spots.focusSoon() }
}

/** The A–Z rail: the letter of the first title in view in the accent; the remote can walk it and jump. */
@Composable
private fun LetterRail(current: State<Char?>, arrivals: TvArrivals, onLetter: (Char) -> Unit) {
    Column(Modifier.width(32.bp).padding(top = 6.bp + 10.bp), verticalArrangement = Arrangement.spacedBy(2.bp)) {
        // Once the cards are there, some at a time: all 27 took longer than a row of cards.
        for (letters in LetterGroups) TvArrival(arrivals, Modifier.size(32.bp, (26 * letters.length - 2).bp), later = true) {
            Column(verticalArrangement = Arrangement.spacedBy(2.bp)) { for (ch in letters) Letter(ch, current, onLetter) }
        }
    }
}

private val LetterGroups = Letters.chunked(3)

@Composable
private fun Letter(ch: Char, current: State<Char?>, onLetter: (Char) -> Unit) {
    val accent = LocalAccent.current
    // Scrolling to another letter only draws the two that change.
    val here by remember(current) { derivedStateOf { current.value == ch } }
    TvPressable({ onLetter(ch) }) { focused ->
        Box(
            Modifier.width(32.bp).height(24.bp).clip(RoundedCornerShape(8.bp)).background(if (focused) SeedyColors.Inverse else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            SText(
                ch.toString(), size = 14.bsp, weight = 800, lineHeight = 24f / 14f,
                color = when {
                    focused -> SeedyColors.InkInverse
                    here -> accent
                    else -> SeedyColors.Text3
                },
            )
        }
    }
}

@Composable
private fun Suggestions(state: LibraryViewModel.State, actions: TvLibraryActions) {
    val rows = state.suggestions
    val first = remember { FocusRequester() }
    if (rows == null) return
    if (rows.isEmpty()) {
        TvMessage(t("Nothing to suggest yet"), t("Watch a few titles and suggestions will show up here."))
        return
    }
    val arrivals = rememberTvArrivals()
    val room = rememberTvCardRoom()
    LazyColumn(Modifier.fillMaxSize().offset(x = (-10).bp).bringsIn(arrivals), state = rememberTvListState(300.bp), contentPadding = PaddingValues(start = 10.bp, bottom = 120.bp), verticalArrangement = Arrangement.spacedBy(20.bp)) {
        itemsIndexed(rows, key = { _, it -> it.title }) { r, row ->
            Column(verticalArrangement = Arrangement.spacedBy(4.bp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.bp)) {
                    SText(row.title, size = 24.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                    if (row.sub.isNotEmpty()) SText(row.sub, Modifier.padding(bottom = 2.bp), size = 17.bsp, color = SeedyColors.Text3, maxLines = 1)
                }
                LazyRow(Modifier.offset(x = (-10).bp).bringsIn(arrivals), state = rememberTvRowState(6), contentPadding = PaddingValues(start = 10.bp, end = 96.bp, top = 14.bp, bottom = 10.bp), horizontalArrangement = Arrangement.spacedBy(28.bp)) {
                    itemsIndexed(row.items, key = { _, it -> it.id }) { i, item ->
                        val landing = r == 0 && i == 0
                        val meta = item.libraryMetaLong
                        TvArrival(arrivals, Modifier.width(302.bp).then(room.of(meta)), first = landing) {
                            TvGridCard(item, { actions.onOpen(item) }, Modifier.width(302.bp).maybeFocus(if (landing) first else null), meta)
                        }
                    }
                }
            }
        }
    }
    FocusWhen(true, first)
}

/** Holds a genre's place until it's made. */
private val GenreRoom = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SeedyColors.Surface, RoundedCornerShape(16.bp))

@Composable
private fun Genres(state: LibraryViewModel.State, actions: TvLibraryActions) {
    val tiles = state.genres ?: return
    val images = LocalViewer.current.images
    val first = remember { FocusRequester() }
    if (tiles.isEmpty()) {
        TvMessage(t("No genres yet"), t("Genres come from each title's metadata."))
        return
    }
    val arrivals = rememberTvArrivals()
    LazyVerticalGrid(
        GridCells.Fixed(5), Modifier.fillMaxSize().offset(x = (-10).bp, y = (-10).bp).padding(end = 54.bp + 46.bp).bringsIn(arrivals), state = rememberTvGridState(),
        contentPadding = PaddingValues(start = 10.bp, end = 10.bp, top = 16.bp, bottom = 120.bp),
        horizontalArrangement = Arrangement.spacedBy(28.bp), verticalArrangement = Arrangement.spacedBy(28.bp),
    ) {
        itemsIndexed(tiles, key = { _, it -> it.name }) { i, tile ->
            TvArrival(arrivals, GenreRoom, first = i == 0) {
                TvPressable({ actions.onGenre(tile.name) }, if (i == 0) Modifier.focusRequester(first) else Modifier) { focused ->
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).focusRing(focused, radius = 16.bp).clip(RoundedCornerShape(16.bp))) {
                        Artwork(tile.art?.let { images?.backdrop(it, 480) ?: images?.landscape(it, 480) }, Modifier.matchParentSize())
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f))))
                        SText(tile.name, Modifier.align(Alignment.BottomStart).padding(18.bp), size = 24.bsp, weight = 800, color = SeedyColors.White, maxLines = 2)
                    }
                }
            }
        }
    }
    FocusWhen(true, first)
}

/** Sort: the orders, then ascending or descending. */
@Composable
fun TvSortPanel(sort: Sort, descending: Boolean, onPick: (Sort, Boolean) -> Unit, onDismiss: () -> Unit) {
    TvSidePanel(t("Sort by"), onDismiss) { first ->
        for (s in Sort.entries) TvChoice(t(s.label), s == sort, { onPick(s, if (s == sort) descending else s.descending) }, if (s == sort) Modifier.focusRequester(first) else Modifier)
        if (sort != Sort.Random) {
            TvPanelLabel(t("Order"))
            TvChoice(t("Ascending"), !descending, { onPick(sort, false) })
            TvChoice(t("Descending"), descending, { onPick(sort, true) })
        }
    }
}

/** Filters: each choice applies at once (the grid behind follows). */
@Composable
fun TvFilterPanel(state: LibraryViewModel.State, onChange: (Filters) -> Unit, onDismiss: () -> Unit) {
    val f = state.filters
    // Read when a choice is pressed: the choices that stay as they are don't compose again with each one made.
    val now by rememberUpdatedState(f)
    TvSidePanel(t("Filters"), onDismiss) { first ->
        TvChoice(t("Clear all"), false, { onChange(Filters()) }, Modifier.focusRequester(first), sub = if (f.count > 0) andList(f.labels) else null)
        TvPanelLabel(t("Show only"))
        for (flag in Flag.entries.take(4)) TvChoice(t(flag.label), flag in f.flags, { onChange(now.toggle(flag)) })
        TvPanelLabel(t("Quality"))
        for (flag in Flag.entries.drop(4)) TvChoice(t(flag.label), flag in f.flags, { onChange(now.toggle(flag)) })
        val o = state.options ?: return@TvSidePanel
        // These start under the screen's edge: a few come in each frame, so a long list doesn't hold up the panel.
        val all = o.genres.size + o.decades.size + o.ratings.size
        var ready by remember(o) { mutableIntStateOf(0) }
        LaunchedEffect(o) {
            while (ready < all) {
                withFrameNanos { }
                ready += 4
            }
        }
        val decades = ready - o.genres.size
        val ratings = decades - o.decades.size
        if (ready > 0 && o.genres.isNotEmpty()) {
            TvPanelLabel(t("Genres"))
            for (g in o.genres.take(ready)) TvChoice(g, g in f.genres, { onChange(now.toggleGenre(g)) })
        }
        if (decades > 0 && o.decades.isNotEmpty()) {
            TvPanelLabel(t("Decades"))
            for (d in o.decades.take(decades)) TvChoice("${d}s", d in f.decades, { onChange(now.toggleDecade(d)) })
        }
        if (ratings > 0 && o.ratings.isNotEmpty()) {
            TvPanelLabel(t("Parental rating"))
            for (r in o.ratings.take(ratings)) TvChoice(r, r in f.ratings, { onChange(now.toggleRating(r)) })
        }
    }
}
