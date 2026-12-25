package io.github.arkmind.seedy.tv.offline

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.format.Images
import io.github.arkmind.seedy.core.format.episodeShort
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineAction
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineIndex
import io.github.arkmind.seedy.core.offline.OfflineLibrary
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.player.offline.OfflineWatch
import io.github.arkmind.seedy.tv.browse.TvGridCard
import io.github.arkmind.seedy.tv.details.TvDetailsActions
import io.github.arkmind.seedy.tv.details.TvDetailsScreen
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.nav.TvNav
import io.github.arkmind.seedy.tv.nav.TvPageMotion
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.parts.TvBigButton
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.player.TvPlayerRoute
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.ui.components.Medu
import io.github.arkmind.seedy.ui.components.MeduMood
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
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

private data object OfflinePlaces

/**
 * Offline mode on the TV (the phone's offline boards, for the remote): only what's saved. Home has Medu asleep with
 * Try again and Downloads, then Continue watching and what's on this TV; the rail keeps Home and Downloads. It goes
 * back online by itself once the server answers, or on Try again.
 */
@Composable
fun TvOfflineApp(core: SeedyCore, session: UserSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val images = remember(session) { Images(session.api, core.offline::offlineArt) }
    val viewer = rememberViewer(session, images).copy(requests = false)
    val stack = remember(session) { mutableStateListOf<Any>(OfflinePlaces) }
    val nav = remember(stack) { TvNav(stack) }
    var place by rememberSaveable { mutableStateOf(TvPlace.Home) }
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
    LaunchedEffect(session) {
        OfflineEngine.get(context)
        OfflineWatch.reconnect(context, core) { stack.lastOrNull() is TvRoute.Player }
    }
    CompositionLocalProvider(LocalViewer provides viewer, LocalSession provides session, LocalCore provides core, LocalTvNav provides nav) {
        NavDisplay(
            backStack = stack,
            onBack = { nav.back() },
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
            transitionSpec = { TvPageMotion.open },
            popTransitionSpec = { TvPageMotion.back },
            predictivePopTransitionSpec = { TvPageMotion.back },
            entryProvider = entryProvider {
                entry<OfflinePlaces> {
                    BackHandler(enabled = place != TvPlace.Home) { place = TvPlace.Home }
                    val overlay = remember { OverlayHost() }
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalOverlayHost provides overlay) {
                            when (place) {
                                TvPlace.Downloads -> TvDownloadsPlace(session, onOpen = nav::open, onSettings = { nav.go(TvRoute.Settings) })
                                else -> TvOfflineHome(session, nav, trying, tryAgain) { place = TvPlace.Downloads }
                            }
                        }
                        TvRail(
                            places = listOf(TvPlace.Home, TvPlace.Downloads),
                            current = place,
                            onPlace = { place = it },
                            onProfile = { scope.launch { core.sessions.switchProfile() } },
                            onSettings = { nav.go(TvRoute.Settings) },
                        )
                        overlay.content?.invoke()
                    }
                }
                entry<TvRoute.Details> { Overlaid { TvOfflineDetails(session, it.id, nav) } }
                entry<TvRoute.Downloads> { Overlaid { TvDownloadsPlace(session, onOpen = nav::open, onSettings = { nav.go(TvRoute.Settings) }, start = 96.bp) } }
                entry<TvRoute.Player> { TvPlayerRoute(it.id, it.startTicks) }
                // Settings offline: Downloads alone (the rest needs the server).
                entry<TvRoute.Settings> { TvOfflineSettings { nav.go(TvRoute.Downloads) } }
            },
        )
    }
}

/** A page with its own dialog layer. */
@Composable
private fun Overlaid(content: @Composable () -> Unit) {
    val overlay = remember { OverlayHost() }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalOverlayHost provides overlay, content = content)
        overlay.content?.invoke()
    }
}

/** Saved titles with this TV's changes on them (where they were left, favorites). */
@Composable
private fun savedView(session: UserSession): Triple<OfflineIndex.Key, List<OfflineEntry>, OfflineLibrary.Local> {
    val core = checkNotNull(LocalCore.current)
    val key = remember(session) { OfflineSync.keyOf(session) }
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val progress by core.offline.progress.collectAsStateWithLifecycle()
    val actions by core.offline.actions.collectAsStateWithLifecycle()
    return Triple(key, all[key].orEmpty(), OfflineLibrary.Local(progress[key].orEmpty(), actions[key].orEmpty()))
}

/** Home offline: Medu asleep, "You're offline", Try again and Downloads, then the saved rows. */
@Composable
private fun TvOfflineHome(session: UserSession, nav: TvNav, trying: Boolean, onTry: () -> Unit, onDownloads: () -> Unit) {
    val (_, entries, local) = savedView(session)
    val view = remember(entries) { OfflineLibrary.view(entries) }
    val watching = remember(entries, local) {
        entries.filter { it.done }.map { local.apply(it.item) }
            .filter { it.inProgress && it.userData?.played != true }
            .sortedByDescending { it.userData?.lastPlayedDate }
    }
    val first = remember { FocusRequester() }
    // The list itself starts past the rail, so Right from the rail finds it.
    LazyColumn(Modifier.fillMaxSize().background(SeedyColors.Bg).padding(start = RailInset), contentPadding = PaddingValues(top = 64.bp, bottom = 96.bp), verticalArrangement = Arrangement.spacedBy(36.bp)) {
        item(key = "medu") {
            Row(Modifier.padding(end = 96.bp).fillMaxWidth().clip(RoundedCornerShape(28.bp)).background(SeedyColors.Panel).padding(36.bp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(36.bp)) {
                Medu(MeduMood.Sleepy, 150.bp, glow = false)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.bp)) {
                    SText(t("You're offline"), size = 44.bsp, weight = 900, color = SeedyColors.White)
                    SText(
                        tn(view.titles, "The {n} title on this TV still plays. What you watch syncs when you're back.", "The {n} titles on this TV still play. What you watch syncs when you're back."),
                        size = 22.bsp, lineHeight = 1.45f, color = Color(0xFFB4B4B4),
                    )
                    Row(Modifier.padding(top = 14.bp), horizontalArrangement = Arrangement.spacedBy(20.bp)) {
                        TvBigButton(if (trying) t("Trying…") else t("Try again"), { if (!trying) onTry() }, Modifier.focusRequester(first), icon = OfflineIcons.Retry, primary = true)
                        TvBigButton(t("Downloads"), onDownloads, icon = WebIcons.Download)
                    }
                }
            }
        }
        if (watching.isNotEmpty()) {
            item(key = "watching") {
                Row(t("Continue watching"), watching, { it.id }) { item ->
                    TvGridCard(
                        item, { nav.go(TvRoute.Player(item.id)) }, Modifier.width(372.bp),
                        meta = listOfNotNull(if (item.type == BaseItemKind.EPISODE) item.seriesName + " · " + item.episodeShort.replace(" · ", "") else null, timeLeft(item.remainingSeconds)).joinToString(" · "),
                    )
                }
            }
        }
        if (view.shows.isNotEmpty()) {
            item(key = "shows") {
                Row(t("Shows on this TV"), view.shows, { it.series.id }) { s ->
                    TvGridCard(s.series, { nav.open(s.series) }, Modifier.width(372.bp), meta = tn(s.episodes.size, "{n} episode", "{n} episodes"))
                }
            }
        }
        if (view.movies.isNotEmpty()) {
            item(key = "movies") {
                Row(t("Movies on this TV"), view.movies, { it.itemId }) { e ->
                    val item = local.apply(e.item)
                    TvGridCard(item, { nav.open(item) }, Modifier.width(372.bp), meta = listOfNotNull(item.productionYear?.toString(), OfflineText.size(e.size)).joinToString(" · "))
                }
            }
        }
    }
    LaunchedEffect(Unit) { first.focusSoon() }
}

@Composable
private fun <T> Row(title: String, items: List<T>, key: (T) -> Any, card: @Composable (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.bp)) {
        SText(title, size = 26.bsp, weight = 800, color = SeedyColors.White)
        LazyRow(
            Modifier.offset(x = (-12).bp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 12.bp, end = 96.bp, top = 12.bp, bottom = 12.bp),
            horizontalArrangement = Arrangement.spacedBy(32.bp),
        ) { items(items, key = key) { card(it) } }
    }
}

/** A title's page from what's saved: episodes not on this TV are faded and don't play; Watched and the heart wait for the server. */
@Composable
private fun TvOfflineDetails(session: UserSession, id: UUID, nav: TvNav) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val (key, entries, local) = savedView(session)
    var season by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<OfflineEntry?>(null) }
    val state = remember(entries, local, season) {
        OfflineLibrary.details(entries, { core.offline.show(key, it) }, local, id, season?.let(UUID::fromString))
    } ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val item = state.item ?: return
    val byId = entries.associateBy { it.itemId }
    val series = item.type == BaseItemKind.SERIES
    fun watchlisted(): Boolean {
        val listed = core.offline.profile(key)?.watchlist.orEmpty().map { it.replace("-", "") }.toSet()
        val change = local.actions.lastOrNull { it.kind == "watchlist" && it.itemId == item.id.toString() }
        return change?.on ?: (item.id.toString().replace("-", "") in listed)
    }
    val shown = state.shownEpisodes.orEmpty()
    val here = shown.count { byId[it.id.toString()]?.done == true }
    TvDetailsScreen(
        state,
        TvDetailsActions(
            onPlay = { nav.go(TvRoute.Player(state.target?.item?.id ?: item.id)) },
            onStartOver = { nav.go(TvRoute.Player(item.id, startTicks = 0)) },
            onEpisode = { ep ->
                val e = byId[ep.id.toString()]
                if (e?.done == true) nav.go(TvRoute.Player(ep.id))
            },
            onOpen = nav::open,
            onPlayed = {
                val target = if (series) state.target?.item else item
                if (target != null) scope.launch { core.offline.saveProgress(key, target.id, 0, played = target.userData?.played != true, synced = false) }
            },
            onFavorite = {
                scope.launch { core.offline.addAction(key, OfflineAction(item.id.toString(), "favorite", item.userData?.isFavorite != true, System.currentTimeMillis(), item.name.orEmpty())) }
            },
            onWatchlist = if (session.seedy?.watchlist == true) ({
                scope.launch { core.offline.addAction(key, OfflineAction(item.id.toString(), "watchlist", !watchlisted(), System.currentTimeMillis(), item.name.orEmpty())) }
            }) else null,
            watchlisted = watchlisted(),
            onSeason = { season = it.toString() },
            saved = TvSavedUi(
                label = t("On this TV"), icon = WebIcons.Check,
                onClick = {
                    if (series) nav.go(TvRoute.Downloads) else byId[item.id.toString()]?.takeIf { it.done }?.let { removing = it }
                },
                episode = { ep -> byId[ep.id.toString()]?.let { e -> e.state to (if (e.done) 1f else 0f) } },
                offline = true,
                note = if (series) tn(shown.size, "{here} of {n} episode is on this TV", "{here} of {n} episodes are on this TV", "here" to here) else null,
            ),
        ),
        canRequest = false,
    )
    removing?.let { e ->
        TvAskDialog(
            t("Remove {title} from this TV?", "title" to OfflineText.name(e.item)), t("You can download it again later. Where you stopped stays."), t("Remove"),
            onConfirm = {
                removing = null
                scope.launch { OfflineDownloads.remove(context, key, setOf(e.itemId)) }
            },
            onDismiss = { removing = null },
        )
    }
}

/** Settings offline: the Downloads section alone. */
@Composable
private fun TvOfflineSettings(onManage: () -> Unit) {
    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        Column(Modifier.padding(start = 176.bp, end = 176.bp, top = 64.bp).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 160.bp)) {
            SText(t("Downloads"), Modifier.padding(horizontal = 24.bp), size = 40.bsp, weight = 900, color = SeedyColors.White)
            SText(
                t("What Seedy keeps on this TV for when there's no connection. The rest of Settings comes back with the server."),
                Modifier.padding(start = 24.bp, end = 24.bp, top = 8.bp, bottom = 6.bp), size = 19.bsp, lineHeight = 1.45f, color = SeedyColors.Text2,
            )
            TvDownloadsSection({ null }, onManage)
        }
    }
}

/** "Back online, all synced": what the server got from this TV while it was offline; goes after a few seconds or on OK. */
@Composable
fun TvBackOnlineNote(modifier: Modifier = Modifier) {
    val sent by OfflineSync.sent.collectAsStateWithLifecycle()
    val s = sent
    LaunchedEffect(s) {
        if (s != null) {
            delay(9000)
            OfflineSync.shown()
        }
    }
    AnimatedVisibility(s != null, modifier, enter = slideInVertically { it / 2 } + fadeIn(), exit = fadeOut()) {
        val summary = s ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(26.bp)
        Row(
            Modifier.width(820.bp).shadow(40.bp, shape).clip(shape).background(SeedyColors.Surface).border(2.bp, SeedyColors.Surface2, shape).padding(26.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.bp),
        ) {
            Box(Modifier.size(64.bp).clip(RoundedCornerShape(18.bp)).background(SeedyColors.Ok.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                SIcon(OfflineIcons.Retry, size = 32.bp, color = SeedyColors.Ok, stroke = 2.2f)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.bp)) {
                SText(t("Back online, all synced"), size = 26.bsp, weight = 800, color = SeedyColors.White)
                SText(OfflineText.backOnline(summary, OfflineEngine.peek()?.unfinished() == true), size = 20.bsp, lineHeight = 1.45f, color = Color(0xFFB4B4B4))
            }
        }
    }
}

/** An episode card's look offline: faded when it isn't on this TV. */
internal fun offlineAlpha(saved: Pair<OfflineState, Float>?, offline: Boolean): Float = if (offline && saved?.first != OfflineState.Done) 0.4f else 1f

