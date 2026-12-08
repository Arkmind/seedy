package io.github.arkmind.seedy.mobile.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.format.Images
import io.github.arkmind.seedy.core.format.episodeShort
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.progress
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.runtime
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.format.year
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.Connectivity
import io.github.arkmind.seedy.core.offline.OfflineAction
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineIndex
import io.github.arkmind.seedy.core.offline.OfflineLibrary
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.mobile.browse.topInset
import io.github.arkmind.seedy.mobile.details.DetailsActions
import io.github.arkmind.seedy.mobile.details.DetailsScreen
import io.github.arkmind.seedy.mobile.details.OfflineChip
import io.github.arkmind.seedy.mobile.details.SavedUi
import io.github.arkmind.seedy.mobile.nav.LocalMobileNav
import io.github.arkmind.seedy.mobile.nav.MobileNav
import io.github.arkmind.seedy.mobile.nav.Route
import io.github.arkmind.seedy.mobile.parts.HeaderButton
import io.github.arkmind.seedy.mobile.parts.Tab
import io.github.arkmind.seedy.mobile.parts.TabBar
import io.github.arkmind.seedy.mobile.parts.phoneTabs
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.mobile.player.PlayerRoute
import io.github.arkmind.seedy.mobile.settings.DownloadsPage
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.components.BrandMark
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.Medu
import io.github.arkmind.seedy.ui.components.MeduMood
import io.github.arkmind.seedy.ui.components.OverlayHost
import io.github.arkmind.seedy.ui.components.ProfileSquare
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalSession
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.rememberViewer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

private data object OfflineTabs

/**
 * Offline mode on the phone (boards "Android · Offline, home" and "· Offline, series details"): only what's saved,
 * Home with Medu asleep, Libraries as the Downloads page, the Watchlist's saved titles, Requests greyed out. It goes
 * back online by itself once the server answers, or on Try again.
 */
@Composable
fun OfflineApp(core: SeedyCore, session: UserSession, appVersion: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val images = remember(session) { Images(session.api, core.offline::art) }
    val viewer = rememberViewer(session, images).copy(requests = false)
    val stack = remember(session) { mutableStateListOf<Any>(OfflineTabs) }
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val nav = remember(stack) { MobileNav(stack) { tab = it } }
    val tabs = phoneTabs(watchlist = session.seedy?.watchlist == true, requests = true)
    var trying by remember { mutableStateOf(false) }
    val tryAgain: () -> Unit = {
        if (!trying) {
            trying = true
            scope.launch {
                core.sessions.goOnline()
                trying = false
            }
        }
    }
    // The connection's back: the server, if it answers (a player keeps playing what's saved).
    LaunchedEffect(session) {
        OfflineEngine.get(context)
        Connectivity.flow(context).collect { online ->
            if (online && stack.lastOrNull() !is Route.Player) {
                delay(1500)
                core.sessions.goOnline()
            }
        }
    }
    CompositionLocalProvider(LocalViewer provides viewer, LocalSession provides session, LocalCore provides core, LocalMobileNav provides nav) {
        NavDisplay(
            backStack = stack,
            onBack = { nav.back() },
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
            entryProvider = entryProvider {
                entry<OfflineTabs> {
                    Frame(tabs, tab, nav) {
                        when (tab) {
                            Tab.Libraries -> DownloadsScreen(session, onBack = null, onSettings = { nav.go(Route.SettingsPage("downloads")) }, onOpen = nav::open, bottomPadding = 0.dp)
                            Tab.Watchlist, Tab.Favorites -> SavedWatchlist(session, tab == Tab.Favorites, nav)
                            else -> OfflineHome(session, nav, trying, tryAgain)
                        }
                    }
                }
                entry<Route.Details> { Frame(tabs, tab, nav) { OfflineDetailsRoute(session, it.id, nav) } }
                entry<Route.Downloads> { Frame(tabs, tab, nav) { DownloadsScreen(session, onBack = nav::back, onSettings = { nav.go(Route.SettingsPage("downloads")) }, onOpen = nav::open, bottomPadding = 0.dp) } }
                entry<Route.SettingsPage> { DownloadsPage(session, onBack = nav::back, onManage = { nav.go(Route.Downloads) }) }
                entry<Route.Search> { OfflineSearch(session, nav) }
                entry<Route.Player> { PlayerRoute(it.id, it.startTicks, it.maxBitrate) }
            },
        )
    }
}

/** A page over the tab bar (Requests greyed out: it needs the server). */
@Composable
private fun Frame(tabs: List<Tab>, current: Tab, nav: MobileNav, content: @Composable () -> Unit) {
    val overlay = remember { OverlayHost() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
            Box(Modifier.weight(1f)) { CompositionLocalProvider(LocalOverlayHost provides overlay, content = content) }
            TabBar(tabs, current, nav::toTab, disabled = setOf(Tab.Requests))
        }
        overlay.content?.invoke()
    }
}

/** Saved titles with this device's changes on them (where they were left, favorites). */
@Composable
private fun savedView(session: UserSession): Triple<OfflineIndex.Key, List<OfflineEntry>, OfflineLibrary.Local> {
    val core = checkNotNull(LocalCore.current)
    val key = remember(session) { OfflineSync.keyOf(session) }
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val progress by core.offline.progress.collectAsStateWithLifecycle()
    val actions by core.offline.actions.collectAsStateWithLifecycle()
    return Triple(key, all[key].orEmpty(), OfflineLibrary.Local(progress[key].orEmpty(), actions[key].orEmpty()))
}

/** Board "Android · Offline, home": Medu asleep with Try again and Downloads, then what's saved. */
@Composable
private fun OfflineHome(session: UserSession, nav: MobileNav, trying: Boolean, onTry: () -> Unit) {
    val viewer = LocalViewer.current
    val (_, entries, local) = savedView(session)
    val view = remember(entries) { OfflineLibrary.view(entries) }
    val watching = remember(entries, local) {
        entries.filter { it.done }.map { local.apply(it.item) }
            .filter { it.inProgress && it.userData?.played != true }
            .sortedByDescending { it.userData?.lastPlayedDate }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = topInset(), bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BrandMark(viewer.brand, Modifier.weight(1f))
                OfflineChip(background = SeedyColors.Surface)
                HeaderButton(WebIcons.Search, { nav.go(Route.Search) }, stroke = 2.2f)
                Box(Modifier.size(44.dp).clip(CircleShape).tap { nav.go(Route.SettingsPage("downloads")) }, contentAlignment = Alignment.Center) {
                    ProfileSquare(viewer.name, viewer.imageUrl, 0, size = 34.dp, radius = 17.dp, letterSize = 14.sp)
                }
            }
        }
        item(key = "medu") {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(SeedyColors.Panel).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Medu(MeduMood.Sleepy, 64.dp, glow = false)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SText(t("You're offline"), size = 19.sp, weight = 900, color = SeedyColors.White)
                        val n = view.titles
                        SText(
                            tn(n, "The {n} title on this phone still plays. What you watch syncs when you're back.", "The {n} titles on this phone still play. What you watch syncs when you're back."),
                            size = 13.sp, lineHeight = 1.45f, color = Color(0xFFB4B4B4),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp)).background(SeedyColors.Inverse).tap(enabled = !trying, onClick = onTry),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SIcon(OfflineIcons.Retry, size = 17.dp, color = SeedyColors.InkInverse, stroke = 2.2f)
                        SText(if (trying) t("Trying…") else t("Try again"), size = 14.sp, weight = 800, color = SeedyColors.InkInverse)
                    }
                    Row(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF242424)).tap { nav.go(Route.Downloads) },
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SIcon(WebIcons.Download, size = 17.dp, color = SeedyColors.White, stroke = 2.2f)
                        SText(t("Downloads"), size = 14.sp, weight = 700, color = SeedyColors.White)
                    }
                }
            }
        }
        if (watching.isNotEmpty()) {
            item(key = "watching") {
                Rail(t("Continue watching")) {
                    items(watching, key = { it.id }) { item ->
                        Card(item, tag = if (item.type == BaseItemKind.EPISODE) item.episodeShort else t("Movie"), title = item.seriesName ?: item.name.orEmpty(),
                            meta = listOfNotNull(if (item.type == BaseItemKind.EPISODE) "${item.episodeShort.replace(" · ", "")} · ${item.name.orEmpty()}" else t("Movie"), timeLeft(item.remainingSeconds)).joinToString(" · "),
                            progress = item.progress) { nav.go(Route.Player(item.id)) }
                    }
                }
            }
        }
        if (view.shows.isNotEmpty()) {
            item(key = "shows") {
                Rail(t("Shows on this phone")) {
                    items(view.shows, key = { it.series.id }) { s ->
                        val seasons = s.episodes.mapNotNull { it.item.parentIndexNumber }.distinct().sorted()
                        val where = if (seasons.size == 1) t("Season {n}", "n" to seasons.first()) else tn(seasons.size, "{n} season", "{n} seasons")
                        Card(s.series, title = s.series.name.orEmpty(), meta = tn(s.episodes.size, "{n} episode", "{n} episodes") + " · " + where) { nav.open(s.series) }
                    }
                }
            }
        }
        if (view.movies.isNotEmpty()) {
            item(key = "movies") {
                Rail(t("Movies on this phone")) {
                    items(view.movies, key = { it.itemId }) { e ->
                        val item = local.apply(e.item)
                        val meta = listOfNotNull(item.year?.toString(), if (item.userData?.played == true) t("watched") else item.runtime.takeIf { it.isNotEmpty() }).joinToString(" · ")
                        Card(item, title = item.name.orEmpty(), meta = meta, progress = if (item.inProgress) item.progress else null) { nav.open(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Rail(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column(Modifier.padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SText(title, Modifier.padding(horizontal = 20.dp), size = 16.sp, weight = 800, color = SeedyColors.White)
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** The offline rows' 16:9 card: its picture (tag, progress), title and line. */
@Composable
private fun Card(item: BaseItemDto, title: String, meta: String, tag: String? = null, progress: Float? = null, onClick: () -> Unit) {
    val viewer = LocalViewer.current
    Column(Modifier.width(232.dp).tap(onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(SeedyColors.Surface)) {
            Artwork(viewer.images?.landscape(item, 480, viewer.episodeImages), Modifier.matchParentSize())
            if (!tag.isNullOrEmpty()) {
                SText(tag, Modifier.padding(8.dp).clip(RoundedCornerShape(7.dp)).background(SeedyColors.ScrimSoft).padding(horizontal = 8.dp, vertical = 3.dp), size = 11.sp, weight = 700, color = SeedyColors.Text, maxLines = 1)
            }
            if (progress != null && progress > 0f) {
                Box(Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.24f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(SeedyColors.White))
                }
            }
        }
        Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SText(title, size = 13.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
            if (meta.isNotEmpty()) SText(meta, size = 12.sp, color = SeedyColors.Text3, maxLines = 1)
        }
    }
}

/**
 * Board "Android · Offline, series details": the details page from what's saved. Play, Watched and Favorite work (the
 * server hears about them once it's back); episodes not on the phone are faded.
 */
@Composable
private fun OfflineDetailsRoute(session: UserSession, id: UUID, nav: MobileNav) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val (key, entries, local) = savedView(session)
    var season by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<OfflineEntry?>(null) }
    val state = remember(entries, local, season) {
        OfflineLibrary.details(entries, { core.offline.show(key, it) }, local, id, season?.let(UUID::fromString))
    } ?: run {
        // Nothing of it is saved any more (removed from the Downloads page): back.
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val item = state.item ?: return
    val byId = entries.associateBy { it.itemId }
    val engine = remember { OfflineEngine.get(context) }
    fun watchlisted(): Boolean {
        val listed = core.offline.profile(key)?.watchlist.orEmpty().map { it.replace("-", "") }.toSet()
        val change = local.actions.lastOrNull { it.kind == "watchlist" && it.itemId == item.id.toString() }
        return change?.on ?: (item.id.toString().replace("-", "") in listed)
    }
    val series = item.type == BaseItemKind.SERIES
    val shown = state.shownEpisodes.orEmpty()
    val here = shown.count { byId[it.id.toString()]?.done == true }
    DetailsScreen(
        state = state,
        actions = DetailsActions(
            onBack = nav::back,
            onPlay = { state.target?.item?.let { nav.go(Route.Player(it.id)) } ?: nav.go(Route.Player(item.id)) },
            onEpisode = { ep -> if (byId[ep.id.toString()]?.done == true) nav.go(Route.Player(ep.id)) },
            onStartOver = { nav.go(Route.Player(item.id, startTicks = 0)) },
            onPlayed = {
                val target = if (series) state.target?.item else item
                if (target != null) scope.launch {
                    core.offline.saveProgress(key, target.id, 0, played = target.userData?.played != true, synced = false)
                }
            },
            onFavorite = {
                scope.launch { core.offline.addAction(key, OfflineAction(item.id.toString(), "favorite", item.userData?.isFavorite != true, System.currentTimeMillis(), item.name.orEmpty())) }
            },
            onWatchlist = if (session.seedy?.watchlist == true) ({
                scope.launch { core.offline.addAction(key, OfflineAction(item.id.toString(), "watchlist", !watchlisted(), System.currentTimeMillis(), item.name.orEmpty())) }
            }) else null,
            watchlisted = watchlisted(),
            onSeason = { season = it.toString() },
            saved = SavedUi(
                title = SavedState(OfflineState.Done),
                offline = true,
                onTitle = { nav.go(Route.Downloads) },
                episode = { ep ->
                    val e = byId[ep.id.toString()]
                    when {
                        e?.done == true -> SavedState(
                            OfflineState.Done,
                            meta = listOfNotNull(ep.runtime.takeIf { it.isNotEmpty() }, if (ep.inProgress) timeLeft(ep.remainingSeconds) else t("on this phone")).joinToString(" · "),
                        )
                        e != null && e.state != OfflineState.Failed -> {
                            val pct = engine.download(e.downloadId)?.percentDownloaded?.takeIf { it > 0 }?.toInt()
                            SavedState(e.state, meta = if (pct != null) t("Paused at {pct}% · ends when you're back", "pct" to pct) else t("Downloads when you're back"))
                        }
                        else -> SavedState(null, meta = t("Not on this phone"))
                    }
                },
                onEpisode = { ep -> byId[ep.id.toString()]?.takeIf { it.done }?.let { removing = it } },
                note = if (series) {
                    tn(shown.size, "{here} of {n} episode is on this phone", "{here} of {n} episodes are on this phone", "here" to here) to t("Requests and trailers need the connection")
                } else {
                    val e = byId[item.id.toString()]
                    t("On this phone") + (e?.let { " · " + OfflineText.quality(it.quality) + " · " + OfflineText.size(it.size) } ?: "") to t("Trailers and requests need the connection")
                },
                seasonNote = if (series) t("{n} on this phone", "n" to here) else null,
            ),
        ),
        canRequest = false,
        bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
    )
    removing?.let { e ->
        RemoveSheet(OfflineText.name(e.item), onRemove = {
            removing = null
            scope.launch { io.github.arkmind.seedy.player.offline.OfflineDownloads.remove(context, key, setOf(e.itemId)) }
        }, onDismiss = { removing = null })
    }
}

/** The Watchlist (or Favorites) tab offline: its titles that are on the phone. */
@Composable
private fun SavedWatchlist(session: UserSession, favorites: Boolean, nav: MobileNav) {
    val core = checkNotNull(LocalCore.current)
    val (key, entries, local) = savedView(session)
    val listed = remember(entries) { core.offline.profile(key)?.watchlist.orEmpty().map { it.replace("-", "") }.toSet() }
    val view = remember(entries) { OfflineLibrary.view(entries) }
    val titles = (view.shows.map { local.apply(it.series) } + view.movies.map { local.apply(it.item) }).filter { item ->
        if (favorites) item.userData?.isFavorite == true
        else local.actions.lastOrNull { it.kind == "watchlist" && it.itemId == item.id.toString() }?.on ?: (item.id.toString().replace("-", "") in listed)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(Modifier.padding(top = topInset()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SText(if (favorites) t("Favorites") else t("Watchlist"), Modifier.weight(1f), size = 22.sp, weight = 900, color = SeedyColors.White)
                OfflineChip(background = SeedyColors.Surface)
            }
        }
        if (titles.isEmpty()) {
            item {
                SText(
                    if (favorites) t("None of your favorites are on this phone.") else t("Nothing from your watchlist is on this phone."),
                    size = 13.sp, color = SeedyColors.Text2,
                )
            }
        }
        items(titles, key = { it.id }) { item ->
            Card(item, title = item.name.orEmpty(), meta = listOfNotNull(item.year?.toString(), if (item.type == BaseItemKind.SERIES) t("Show") else t("Movie")).joinToString(" · ")) { nav.open(item) }
        }
    }
}

/** Search offline: the saved titles whose name matches. */
@Composable
private fun OfflineSearch(session: UserSession, nav: MobileNav) {
    val (_, entries, _) = savedView(session)
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val titles = remember(entries) {
        val v = OfflineLibrary.view(entries)
        v.shows.map { it.series } + v.movies.map { it.item }
    }
    val hits = if (query.isBlank()) titles else titles.filter { it.name.orEmpty().contains(query.trim(), ignoreCase = true) }
    Column(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = topInset()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HeaderButton(WebIcons.ArrowLeft, nav::back, stroke = 2.2f)
            Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp)).background(SeedyColors.Surface).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) SText(t("Search what's on this phone"), size = 14.sp, color = SeedyColors.Text3)
                BasicTextField(
                    query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    textStyle = TextStyle(color = SeedyColors.White, fontSize = 14.sp), cursorBrush = SolidColor(SeedyColors.White),
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (hits.isEmpty()) item { SText(t("Nothing on this phone matches."), size = 13.sp, color = SeedyColors.Text2) }
            items(hits, key = { it.id }) { item ->
                Card(item, title = item.name.orEmpty(), meta = listOfNotNull(item.year?.toString(), if (item.type == BaseItemKind.SERIES) t("Show") else t("Movie")).joinToString(" · ")) { nav.open(item) }
            }
        }
    }
}
