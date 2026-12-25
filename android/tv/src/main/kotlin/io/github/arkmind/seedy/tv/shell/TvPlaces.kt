package io.github.arkmind.seedy.tv.shell

import android.app.ActivityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.tv.browse.LocalTvQuickMenu
import io.github.arkmind.seedy.tv.browse.TvQuickMenu
import io.github.arkmind.seedy.tv.browse.TvQuickMenuHost
import io.github.arkmind.seedy.tv.favorites.TvFavoritesPlace
import io.github.arkmind.seedy.tv.favorites.favoritesViewModel
import io.github.arkmind.seedy.tv.home.TvHomeScreen
import io.github.arkmind.seedy.tv.library.TvLibraryRoute
import io.github.arkmind.seedy.tv.library.libraryViewModel
import io.github.arkmind.seedy.tv.livetv.TvLiveTvPlace
import io.github.arkmind.seedy.tv.livetv.liveTvViewModel
import io.github.arkmind.seedy.tv.nav.TvNav
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.offline.TvDownloadsPlace
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.parts.holdsRemote
import io.github.arkmind.seedy.tv.requests.TvRequestsPlace
import io.github.arkmind.seedy.tv.requests.openSeerr
import io.github.arkmind.seedy.tv.requests.requestsViewModel
import io.github.arkmind.seedy.tv.search.TvSearchPlace
import io.github.arkmind.seedy.tv.watchlist.TvWatchlistPlace
import io.github.arkmind.seedy.tv.watchlist.watchlistViewModel
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.CollectionType

/**
 * The rail and its places, under the app's pages ([stack], whose first entry stands for them). [shown] is false once a
 * page has come in over them: they aren't drawn then, nor found by the remote, and their lifecycle stops.
 *
 * Home stays composed behind the pages and the other places (some two dozen cards: building them again at each return
 * stopped the screen for several frames), so it comes back as it was, the remote on the card it left. So does a place
 * of [Grids], behind the pages opened from it. Both make way for a video, and on TVs short of memory. The other places
 * go, and are made again as they were left.
 */
@Composable
internal fun TvPlaces(
    core: SeedyCore,
    session: UserSession,
    stack: SnapshotStateList<Any>,
    nav: TvNav,
    /** Keeps the places' view models while this profile is open. */
    owner: ViewModelStoreOwner,
    home: HomeViewModel,
    chosen: MutableState<TvPlace>,
    shown: () -> Boolean,
) {
    val scope = rememberCoroutineScope()
    val viewer = LocalViewer.current
    val focusManager = LocalFocusManager.current
    var place by chosen
    // A page is over the places, or on its way there.
    val covered by remember(stack) { derivedStateOf { stack.size > 1 } }
    val places = remember(viewer.watchlist, viewer.requests) { tvPlaces(viewer.watchlist, viewer.requests) }
    val mine = remember(session) { OfflineSync.keyOf(session) }
    val downloads by remember(core, mine) { core.offline.entries.map { it[mine].orEmpty().isNotEmpty() }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(core.offline.entries.value[mine].orEmpty().isNotEmpty())
    val quiet = remember(viewer.watchlist, downloads) { tvQuietPlaces(viewer.watchlist, downloads) }
    // Back on a place other than Home goes Home first.
    BackHandler(enabled = place != TvPlace.Home && !covered) { place = TvPlace.Home }

    // The menu closes on one frame and the place chosen comes on the next: in one, OK seemed to do nothing meanwhile.
    var open by remember { mutableStateOf(place) }
    LaunchedEffect(place) {
        if (open == place) return@LaunchedEffect
        withFrameNanos { }
        open = place
    }

    val up = shown()
    var inUse by remember { mutableStateOf(false) }
    // The page has nothing to press yet: the remote doesn't stay on the card beneath it.
    LaunchedEffect(up) { if (!up && inUse) focusManager.clearFocus(force = true) }
    val lifecycle = rememberLifecycleOwner(if (!up) Lifecycle.State.CREATED else if (covered) Lifecycle.State.STARTED else Lifecycle.State.RESUMED)

    // A place's dialogs are drawn over the rail too.
    val overlay = remember { OverlayHost() }
    val quick = remember { TvQuickMenu() }
    val landing = remember { TvLanding() }
    val rested = remember { mutableStateOf<TvPlace?>(null) }
    val shelf = rememberSaveableStateHolder()
    CompositionLocalProvider(LocalLifecycleOwner provides lifecycle, LocalViewModelStoreOwner provides owner) {
        Box(Modifier.fillMaxSize().drawnWhile(shown).onFocusChanged { inUse = it.hasFocus }) {
            Warm(rested, home)
            TvLandingSpot(landing)
            CompositionLocalProvider(LocalOverlayHost provides overlay, LocalTvQuickMenu provides quick) {
                val homeKept = keep(stack, here = open == TvPlace.Home, up = up, covered = covered, quick = quick) { slot ->
                    shelf.SaveableStateProvider(TvPlace.Home) { Box(slot) { HomePlace(home, nav) } }
                }
                val other = open.takeIf { it != TvPlace.Home }
                if (other != null) key(other) {
                    val content = @Composable { OtherPlace(other, home, session, nav, onSearch = { place = TvPlace.Search }) }
                    if (other in Grids) {
                        keep(stack, here = true, up = up, covered = covered, quick = quick) { slot ->
                            shelf.SaveableStateProvider(other) {
                                Box(slot) {
                                    AskAgain(other, covered)
                                    content()
                                }
                            }
                        }
                    } else if (up) shelf.SaveableStateProvider(other) { content() }
                }
                // Another place chosen: the one before starts afresh next time.
                LaunchedEffect(open, homeKept) {
                    for (p in TvPlace.entries) if (p != open && !(p == TvPlace.Home && homeKept)) shelf.removeState(p)
                }
            }
            TvRail(
                places = places,
                quiet = quiet,
                current = place,
                onPlace = { place = it },
                onProfile = { scope.launch { core.sessions.switchProfile() } },
                onSettings = { nav.go(TvRoute.Settings) },
                landing = landing,
                onRest = { rested.value = it },
            )
            // A poster's short menu (hold OK) goes over the rail too.
            CompositionLocalProvider(LocalOverlayHost provides overlay) { TvQuickMenuHost(quick, start = RailInset) }
            overlay.content?.invoke()
        }
    }
}

/** Draws the page, and lets the remote find what's on it, only while [shown]. It keeps its layout: coming back, it's only drawn. */
private fun Modifier.drawnWhile(shown: () -> Boolean): Modifier = layout { measurable, room ->
    val page = measurable.measure(room)
    layout(page.width, page.height) { if (shown()) page.placeWithLayer(0, 0) }
}

/** The places made of cards with a short menu, where [keep] finds the remote's card again. */
private val Grids = setOf(TvPlace.Movies, TvPlace.Shows, TvPlace.Watchlist, TvPlace.Favorites)

/**
 * A place ([content], with the modifier it's given), composed while it's on screen ([here]: it's the one chosen, and
 * [up]) and after that for as long as it's worth keeping; returns whether it's kept.
 *
 * The remote goes back to the card it left. Only cards with the short menu can be found again ([TvQuickMenu.under]):
 * left from anything else (a title of Seerr's, the Wrapped card), the place goes, and finds its spot itself as it's made
 * again.
 */
@Composable
private fun keep(
    stack: SnapshotStateList<Any>,
    here: Boolean,
    up: Boolean,
    covered: Boolean,
    quick: TvQuickMenu,
    content: @Composable (Modifier) -> Unit,
): Boolean {
    val context = LocalContext.current
    val roomy = remember { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice != true }
    val playing by remember(stack) { derivedStateOf { stack.lastOrNull() is TvRoute.Player } }
    val onScreen = here && up
    val inUse = onScreen && !covered
    var keep by remember { mutableStateOf(false) }
    // The card the remote was on when it left.
    var card by remember { mutableStateOf<FocusRequester?>(null) }
    var inside by remember { mutableStateOf(false) }
    val page = remember { FocusRequester() }
    LaunchedEffect(quick) { snapshotFlow { inside to quick.under }.collect { (within, under) -> if (within) card = under } }
    LaunchedEffect(inUse) {
        if (inUse) {
            val back = card
            // The card is gone (watched, removed): the first one in view.
            if (keep && back != null && !back.focusSoon()) page.focusSoon()
            keep = roomy
        } else if (card == null) keep = false
    }
    LaunchedEffect(onScreen, playing) {
        if (onScreen || !playing) return@LaunchedEffect
        // Once the video is on its way: letting go of a place takes a moment too.
        delay(1_500)
        keep = false
        card = null
    }
    if (onScreen || keep) {
        // Behind another place it's as good as closed.
        val lifecycle = rememberLifecycleOwner(if (onScreen) Lifecycle.State.RESUMED else Lifecycle.State.CREATED)
        CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
            content(
                Modifier.fillMaxSize().drawnWhile { here }.onFocusChanged { inside = it.hasFocus }.homeGroup(page) { onScreen },
            )
        }
    }
    return keep
}

/**
 * A kept place (Home, first) as one group for the remote ([page]), closed to it unless [open]. The group starts past the
 * rail, where the cards do, though the place is laid out from the screen's edge: Right, from the menu, only finds what
 * starts to its right.
 */
internal fun Modifier.homeGroup(page: FocusRequester, open: () -> Boolean): Modifier =
    padding(start = RailInset).focusRequester(page).focusProperties { onEnter = { if (!open()) cancelFocusChange() } }.focusGroup()
        .layout { measurable, room ->
            val rail = RailInset.roundToPx()
            val place = measurable.measure(room.copy(minWidth = room.minWidth + rail, maxWidth = room.maxWidth + rail))
            layout(place.width - rail, place.height) { place.place(-rail, 0) }
        }

@Composable
private fun HomePlace(home: HomeViewModel, nav: TvNav) {
    val state by home.state.collectAsStateWithLifecycle()
    TvHomeScreen(
        state, onOpen = nav::open, onPlay = nav::play, onSeerr = { nav.openSeerr(it.mediaType, it.tmdbId, it.jellyfinItemId) },
        onFinish = home::finishWatching,
        onWrapped = { nav.go(TvRoute.Wrapped(it)) },
    )
}

/** The rail's places after Home. */
@Composable
private fun OtherPlace(place: TvPlace, home: HomeViewModel, session: UserSession, nav: TvNav, onSearch: () -> Unit) {
    when (place) {
        TvPlace.Home -> Unit
        TvPlace.Search -> TvSearchPlace()
        TvPlace.Movies -> LibraryPlace(home, CollectionType.MOVIES)
        TvPlace.Shows -> LibraryPlace(home, CollectionType.TVSHOWS)
        TvPlace.LiveTv -> TvLiveTvPlace()
        TvPlace.Watchlist -> TvWatchlistPlace()
        TvPlace.Favorites -> TvFavoritesPlace()
        TvPlace.Requests -> TvRequestsPlace(onSearch = onSearch)
        TvPlace.Downloads -> TvDownloadsPlace(session, onOpen = nav::open, onSettings = { nav.go(TvRoute.Settings) })
    }
}

/**
 * The Watchlist and Favorites ask the server again when a page over them ([covered]) goes, as they do when they're made
 * again: a title may have been added or taken out there. (The libraries keep what they had, in both cases.)
 */
@Composable
private fun AskAgain(place: TvPlace, covered: Boolean) {
    val session = currentSession()
    val ask: () -> Unit = when (place) {
        TvPlace.Watchlist -> watchlistViewModel(session).let { vm -> { vm.refresh() } }
        TvPlace.Favorites -> favoritesViewModel(session).let { vm -> { vm.refresh() } }
        else -> return
    }
    var left by remember { mutableStateOf(false) }
    LaunchedEffect(covered) { if (covered) left = true else if (left) ask() }
}

/** [WarmPlace] by itself: the places aren't composed again as the remote rests on another one. */
@Composable
private fun Warm(rested: MutableState<TvPlace?>, home: HomeViewModel) {
    rested.value?.let { WarmPlace(it, home) }
}

/**
 * [place], where the rail rests, starts loading before OK opens it: its page finds this same view model, its titles
 * there or on their way.
 */
@Composable
private fun WarmPlace(place: TvPlace, home: HomeViewModel) {
    val session = currentSession()
    when (place) {
        TvPlace.Movies, TvPlace.Shows -> {
            val state by home.state.collectAsStateWithLifecycle()
            val type = if (place == TvPlace.Movies) CollectionType.MOVIES else CollectionType.TVSHOWS
            state.libraries.firstOrNull { it.collectionType == type }?.let { libraryViewModel(session, it.id, it) }
        }
        TvPlace.Watchlist -> watchlistViewModel(session)
        TvPlace.Favorites -> favoritesViewModel(session)
        TvPlace.Requests -> requestsViewModel(session)
        TvPlace.LiveTv -> LocalCore.current?.let { liveTvViewModel(session, it) }
        TvPlace.Home, TvPlace.Search, TvPlace.Downloads -> Unit
    }
}

/** The rail's Movies and Shows: the first library of that kind. */
@Composable
private fun LibraryPlace(home: HomeViewModel, type: CollectionType) {
    val state by home.state.collectAsStateWithLifecycle()
    val library = state.libraries.firstOrNull { it.collectionType == type }
    if (library != null) {
        key(library.id) { TvLibraryRoute(library.id, library) }
    } else {
        Box(Modifier.fillMaxSize().padding(start = RailInset).background(SeedyColors.Bg).then(if (state.loading) Modifier else Modifier.holdsRemote()), contentAlignment = Alignment.Center) {
            SText(if (state.loading) "" else t("No library of this kind on this server"), size = 24.bsp, color = SeedyColors.Text2)
        }
    }
}
