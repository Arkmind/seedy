package io.github.arkmind.seedy.mobile.watchlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.feature.WatchlistViewModel
import io.github.arkmind.seedy.core.format.libraryMeta
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.seedy.SeerrItem
import io.github.arkmind.seedy.core.watchlist.WatchlistEntry
import io.github.arkmind.seedy.mobile.browse.Chip
import io.github.arkmind.seedy.mobile.browse.ChipRow
import io.github.arkmind.seedy.mobile.browse.GridCard
import io.github.arkmind.seedy.mobile.browse.GridCardSkeleton
import io.github.arkmind.seedy.mobile.browse.Message
import io.github.arkmind.seedy.mobile.browse.SeerrPoster
import io.github.arkmind.seedy.mobile.browse.TabHeader
import io.github.arkmind.seedy.mobile.browse.fullLine
import io.github.arkmind.seedy.mobile.nav.LocalMobileNav
import io.github.arkmind.seedy.mobile.nav.Route
import io.github.arkmind.seedy.mobile.parts.bleed
import io.github.arkmind.seedy.mobile.parts.tabBarHeight
import io.github.arkmind.seedy.mobile.requests.openSeerr
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import org.jellyfin.sdk.model.api.BaseItemDto

/** The Watchlist tab (no board: the Favorites tab's layout). */
@Composable
fun WatchlistTab() {
    val session = currentSession()
    val nav = LocalMobileNav.current
    val vm = viewModel { WatchlistViewModel(session) }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    WatchlistScreen(
        state, onShow = vm::show, onOpen = nav::open, onTitle = { nav.openSeerr(it.mediaType, it.tmdbId, it.jellyfinItemId) },
        onSearch = { nav.go(Route.Search) }, onRetry = vm::load, bottomPadding = tabBarHeight(),
    )
}

/**
 * The Libraries tab's header, chips per group (All, Movies 2, Shows 1, Not on the server yet 1), then a section per
 * group, newest first: library titles as the library's 2-column cards, titles from Requests as posters, three a row.
 */
@Composable
fun WatchlistScreen(
    state: WatchlistViewModel.State,
    onShow: (WatchlistViewModel.Group?) -> Unit,
    onOpen: (BaseItemDto) -> Unit,
    onTitle: (SeerrItem) -> Unit,
    onSearch: () -> Unit,
    onRetry: () -> Unit,
    bottomPadding: Dp,
) {
    LazyVerticalGrid(
        GridCells.Fixed(2),
        Modifier.fillMaxSize().background(SeedyColors.Bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = bottomPadding + 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        fullLine("top") {
            Column(Modifier.bleed(20.dp, 20.dp)) {
                val total = state.entries.size
                TabHeader(t("Watchlist"), onSearch, count = if (state.loading || total == 0) null else tn(total, "{n} title", "{n} titles"))
                if (state.present.size > 1) {
                    ChipRow(Modifier.padding(top = 12.dp)) {
                        item { Chip(t("All"), state.only == null, { onShow(null) }) }
                        items(state.present, key = { it.first }) { (g, list) -> Chip(t(g.label), state.only == g, { onShow(g) }, count = "${list.size}") }
                    }
                }
            }
        }
        when {
            state.loading -> items(6) { GridCardSkeleton() }
            state.failed -> fullLine("failed") { Message(t("Couldn't load your watchlist"), t("Try again in a moment."), t("Try again"), onRetry) }
            state.present.isEmpty() -> fullLine("empty") {
                Message(t("Your watchlist is empty"), t("Tap the bookmark on any movie or show to save it for later. It leaves once you’ve watched it."))
            }
            else -> for ((group, list) in state.shown) section(group, list, onOpen, onTitle)
        }
    }
}

private fun LazyGridScope.section(group: WatchlistViewModel.Group, list: List<WatchlistEntry>, onOpen: (BaseItemDto) -> Unit, onTitle: (SeerrItem) -> Unit) {
    fullLine("head:$group") {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SText(t(group.label), size = 16.sp, weight = 800, color = SeedyColors.White)
            SText(tn(list.size, "{n} title", "{n} titles"), size = 12.sp, color = SeedyColors.Text3)
        }
    }
    if (group == WatchlistViewModel.Group.Coming) {
        // Three posters a row.
        for (row in list.mapNotNull { it.title }.chunked(3)) {
            fullLine("t:${row.first().mediaType}:${row.first().tmdbId}") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (title in row) SeerrPoster(title, { onTitle(title) }, Modifier.weight(1f))
                    repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    } else {
        items(list.mapNotNull { it.item }, key = { "${group.name}:${it.id}" }) { item -> GridCard(item, { onOpen(item) }, meta = item.libraryMeta) }
    }
}
