package io.github.arkmind.seedy.tv.watchlist

import io.github.arkmind.seedy.core.session.UserSession
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.feature.WatchlistViewModel
import io.github.arkmind.seedy.core.format.libraryMetaLong
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.requests.SeerrTitle
import io.github.arkmind.seedy.core.seedy.SeerrItem
import io.github.arkmind.seedy.tv.browse.TvArrival
import io.github.arkmind.seedy.tv.browse.TvCardSkeleton
import io.github.arkmind.seedy.tv.browse.TvGridCard
import io.github.arkmind.seedy.tv.browse.TvMessage
import io.github.arkmind.seedy.tv.browse.TvTab
import io.github.arkmind.seedy.tv.browse.bringsIn
import io.github.arkmind.seedy.tv.browse.inTurn
import io.github.arkmind.seedy.tv.browse.rememberTvArrivals
import io.github.arkmind.seedy.tv.browse.rememberTvCardRoom
import io.github.arkmind.seedy.tv.browse.rememberTvGridState
import io.github.arkmind.seedy.tv.browse.rememberTvRowState
import io.github.arkmind.seedy.tv.browse.rememberTvSpots
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.holdsRemote
import io.github.arkmind.seedy.tv.parts.rememberRowGrowth
import io.github.arkmind.seedy.tv.requests.TitleCard
import io.github.arkmind.seedy.tv.requests.TitleRoom
import io.github.arkmind.seedy.tv.requests.openSeerr
import io.github.arkmind.seedy.tv.requests.titleAction
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import org.jellyfin.sdk.model.api.BaseItemDto

/** The page's, or the one the rail made as it rested here (TvApp's WarmPlace). */
@Composable
internal fun watchlistViewModel(session: UserSession): WatchlistViewModel = viewModel { WatchlistViewModel(session) }

/** The rail's Watchlist (no board: the TV Favorites place's layout). */
@Composable
fun TvWatchlistPlace() {
    val session = currentSession()
    val nav = LocalTvNav.current
    val vm = watchlistViewModel(session)
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    TvWatchlistScreen(state, onShow = vm::show, onOpen = nav::open, onTitle = { nav.openSeerr(it.mediaType, it.tmdbId, it.jellyfinItemId) })
}

/**
 * As the TV Favorites place: the title and count, the groups as tabs, five cards a row for library titles; titles from
 * Requests as the Requests place's 2:3 cards in a row.
 */
@Composable
fun TvWatchlistScreen(
    state: WatchlistViewModel.State,
    onShow: (WatchlistViewModel.Group?) -> Unit,
    onOpen: (BaseItemDto) -> Unit,
    onTitle: (SeerrItem) -> Unit,
) {
    val spots = rememberTvSpots<String>()
    val arrivals = rememberTvArrivals()
    val room = rememberTvCardRoom()
    // Worked out once per state: each asks every title which group it's in.
    val present = remember(state) { state.present }
    val shown = remember(state) { state.shown }
    val firstKey = shown.firstOrNull()?.second?.firstOrNull()?.key
    Column(Modifier.fillMaxSize().background(SeedyColors.Bg).padding(start = RailInset, top = 64.bp), verticalArrangement = Arrangement.spacedBy(26.bp)) {
        Box(Modifier.height(56.bp), contentAlignment = Alignment.BottomStart) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.bp)) {
                SText(t("Watchlist"), Modifier.alignByBaseline(), size = 44.bsp, weight = 900, lineHeight = 1f, color = SeedyColors.White)
                if (!state.loading && state.total > 0) {
                    SText(tn(state.total, "{n} title", "{n} titles"), Modifier.alignByBaseline(), size = 19.bsp, weight = 600, color = SeedyColors.Text3)
                }
            }
        }
        if (present.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.bp)) {
                TvTab(t("All"), state.only == null, { onShow(null) })
                for ((g, list) in present) TvTab(t(g.label), state.only == g, { onShow(g) }, count = "${list.size}")
            }
        }
        when {
            state.failed -> return@Column TvMessage(t("Couldn't load your watchlist"), t("Try again in a moment."), Modifier.fillMaxWidth().holdsRemote())
            !state.loading && present.isEmpty() -> {
                return@Column TvMessage(t("Your watchlist is empty"), t("Tap the bookmark on any movie or show to save it for later. It leaves once you’ve watched it."), Modifier.fillMaxWidth().holdsRemote())
            }
        }
        val loading = state.loading
        LazyVerticalGrid(
            GridCells.Fixed(5),
            Modifier.fillMaxWidth().weight(1f).offset(x = (-10).bp, y = (-10).bp).padding(end = 110.bp).bringsIn(arrivals),
            state = rememberTvGridState(),
            contentPadding = PaddingValues(start = 10.bp, end = 10.bp, top = 16.bp, bottom = 120.bp),
            horizontalArrangement = Arrangement.spacedBy(28.bp),
            verticalArrangement = Arrangement.spacedBy(26.bp),
        ) {
            if (loading) {
                items(10) { TvCardSkeleton(room) }
                return@LazyVerticalGrid
            }
            for ((group, list) in shown) {
                if (shown.size > 1) {
                    item(key = "h:$group", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                        SText(t(group.label), Modifier.padding(top = 8.bp), size = 24.bsp, weight = 800, color = SeedyColors.White)
                    }
                }
                if (group == WatchlistViewModel.Group.Coming) {
                    item(key = "row:$group", span = { GridItemSpan(maxLineSpan) }, contentType = "titles") {
                        val titles = remember(list) { list.filter { it.title != null } }
                        val growth = rememberRowGrowth()
                        LazyRow(Modifier.bringsIn(arrivals), state = rememberTvRowState(7), horizontalArrangement = Arrangement.spacedBy(28.bp), verticalAlignment = Alignment.Top, contentPadding = PaddingValues(end = 40.bp)) {
                            itemsIndexed(titles, key = { _, it -> it.key }) { i, e ->
                                val title = e.title!!
                                TvArrival(arrivals, TitleRoom, first = spots.lands(e.key, firstKey)) {
                                    val card = remember(title) {
                                        SeerrTitle(
                                            title.tmdbId, title.mediaType, title.title, title.year, title.rating, title.posterPath, title.backdropPath,
                                            title.overview, title.status, title.requestedBy, title.requestedByMe, title.jellyfinItemId,
                                        )
                                    }
                                    TitleCard(
                                        card, upcoming = false, action = titleAction(card), onClick = { onTitle(title) },
                                        modifier = Modifier.focusRequester(spots.at(e.key)).onFocusChanged { if (it.isFocused) spots.last = e.key },
                                        growth = growth, index = i,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(list.filter { it.item != null }, key = { "${group.name}:${it.key}" }) { e ->
                        val item = arrivals.inTurn(e.item!!)
                        val meta = item.libraryMetaLong
                        TvArrival(arrivals, room.of(meta), first = spots.lands(e.key, firstKey)) {
                            TvGridCard(item, { onOpen(item) }, Modifier.focusRequester(spots.at(e.key)), meta, onFocus = { spots.last = e.key })
                        }
                    }
                }
            }
        }
    }
    val ready = !state.loading && present.isNotEmpty()
    LaunchedEffect(ready) { if (ready) spots.focusSoon(firstKey) }
}
