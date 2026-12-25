package io.github.arkmind.seedy.tv

import io.github.arkmind.seedy.tv.shell.TvLanding
import io.github.arkmind.seedy.tv.shell.TvLandingSpot
import io.github.arkmind.seedy.ui.theme.currentSession
import io.github.arkmind.seedy.tv.favorites.favoritesViewModel
import io.github.arkmind.seedy.tv.watchlist.watchlistViewModel
import io.github.arkmind.seedy.tv.requests.requestsViewModel
import io.github.arkmind.seedy.tv.livetv.liveTvViewModel
import io.github.arkmind.seedy.tv.library.libraryViewModel
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.player.CapabilitiesCache
import io.github.arkmind.seedy.player.offline.OfflineWatch
import io.github.arkmind.seedy.tv.offline.TvBackOnlineNote
import io.github.arkmind.seedy.tv.offline.TvDownloadsPlace
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.feature.AddServerViewModel
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.feature.PasswordViewModel
import io.github.arkmind.seedy.core.feature.ProfilesViewModel
import io.github.arkmind.seedy.core.format.Images
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.session.SessionState
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.tv.details.TvDetailsRoute
import io.github.arkmind.seedy.tv.favorites.TvFavoritesPlace
import io.github.arkmind.seedy.tv.watchlist.TvWatchlistPlace
import io.github.arkmind.seedy.tv.library.TvLibraryRoute
import io.github.arkmind.seedy.tv.livetv.TvLiveTvPlace
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.nav.TvNav
import io.github.arkmind.seedy.tv.nav.TvPageMotion
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.player.TvPlayerRoute
import io.github.arkmind.seedy.tv.requests.TvRequestsPlace
import io.github.arkmind.seedy.tv.requests.openSeerr
import io.github.arkmind.seedy.tv.requests.TvSeerrTitleRoute
import io.github.arkmind.seedy.tv.search.TvSearchPlace
import io.github.arkmind.seedy.tv.settings.TvSettingsRoute
import io.github.arkmind.seedy.tv.shell.tvPlaces
import io.github.arkmind.seedy.tv.shell.tvQuietPlaces
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalSession
import io.github.arkmind.seedy.ui.theme.SessionTheme
import org.jellyfin.sdk.model.api.CollectionType
import io.github.arkmind.seedy.tv.home.TvHomeScreen
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.holdsRemote
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.tv.browse.LocalTvQuickMenu
import io.github.arkmind.seedy.tv.browse.TvQuickMenu
import io.github.arkmind.seedy.tv.browse.TvQuickMenuHost
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
import io.github.arkmind.seedy.tv.signin.TvAddServerScreen
import io.github.arkmind.seedy.tv.signin.TvPasswordScreen
import io.github.arkmind.seedy.tv.signin.TvSecondStepScreen
import io.github.arkmind.seedy.core.feature.SecondStepState
import io.github.arkmind.seedy.tv.signin.TvProfilesScreen
import io.github.arkmind.seedy.tv.signin.TvUnreachableScreen
import io.github.arkmind.seedy.ui.theme.rememberRetryClock
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.rememberViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.LocalActivity
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.arkmind.seedy.core.remote.ScreenCommand
import io.github.arkmind.seedy.core.remote.ScreenReceiver
import io.github.arkmind.seedy.tv.remote.LocalTvScreen
import io.github.arkmind.seedy.tv.remote.TvScreen
import io.github.arkmind.seedy.tv.remote.press
import io.github.arkmind.seedy.tv.remote.showMessage
import io.github.arkmind.seedy.tv.update.TvUpdatePrompt
import io.github.arkmind.seedy.ui.update.AppUpdates
import io.github.arkmind.seedy.ui.update.rememberUpdateAllowed
import io.github.arkmind.seedy.tv.watchnext.WatchNextLinks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The Android TV app: the same journey as the phone (server, profile, home), drawn for the remote. */
@Composable
fun TvApp(core: SeedyCore, appVersion: String = "") {
    val state by core.sessions.state.collectAsStateWithLifecycle()
    // The server finder's "Use Quick Connect": the server's sign-in opens on Quick Connect's code.
    var quickConnectNext by rememberSaveable { mutableStateOf(false) }
    val finderQuickConnect = { quickConnectNext = true }
    val context = LocalContext.current
    // Each time Seedy comes to the front: TVs keep it running in the background instead of closing it.
    // Opened anew (not back from there, nor reloaded into another language), it always looks for an update.
    var launched by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        AppUpdates.start(context, launch = !launched)
        launched = true
    }
    LaunchedEffect(Unit) { openWatchNextProfiles(core) }
    SessionTheme(state) {
        when (val s = state) {
            SessionState.Starting -> Unit
            SessionState.NoServer -> AddServerEntry(core, finderQuickConnect)
            is SessionState.SignedOut -> SignInFlow(core, s.server, quickConnectNext, finderQuickConnect) { quickConnectNext = false }
            is SessionState.Unreachable -> Unreachable(core, s.server, finderQuickConnect)
            // Nothing carries over between profiles, also when a Continue watching card goes straight from one to another.
            is SessionState.SignedIn -> key(s.session.server.id, s.session.account.userId) { SignedIn(core, s.session, appVersion) }
            is SessionState.Offline -> io.github.arkmind.seedy.tv.offline.TvOfflineApp(core, s.session)
        }
    }
}

@Composable
private fun AddServerEntry(core: SeedyCore, onQuickConnect: () -> Unit) {
    val vm = viewModel { AddServerViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    TvAddServerScreen(state, onAdd = vm::add, onSearch = vm::search, onQuickConnect = { found -> onQuickConnect(); vm.add(found.address) })
}

/**
 * A card from the home screen's Continue watching row for a profile that isn't the open one ("Who's watching?", or
 * someone else): opens that profile's saved session, and the signed-in app plays the card. Without a saved session (or
 * when it can't open), the card is dropped and the app stays where it is.
 */
private suspend fun openWatchNextProfiles(core: SeedyCore) {
    combine(WatchNextLinks.pending, core.sessions.state) { link, state -> link to state }.collect { (link, state) ->
        if (link == null || state == SessionState.Starting) return@collect
        val session = (state as? SessionState.SignedIn)?.session
        if (session != null && session.server.id == link.server && session.account.userId == link.user) return@collect
        val server = core.store.current().servers.firstOrNull { it.id == link.server }
        val account = server?.account(link.user)
        val token = account?.let { core.sessions.tokenFor(server, it) }
        if (server == null || account == null || token == null || !core.sessions.resume(server, account, token)) WatchNextLinks.clear()
    }
}

private data object ProfilesKey
/** [quickConnect]: open straight on Quick Connect's code (the profiles page's button). */
private data class PasswordKey(val profile: ProfilesViewModel.Profile?, val quickConnect: Boolean = false)
private data object AddServerKey

@Composable
private fun SignInFlow(core: SeedyCore, server: SavedServer, quickConnectFirst: Boolean, onFinderQuickConnect: () -> Unit, onQuickConnectOpened: () -> Unit) {
    val stack = remember(server.id) {
        mutableStateListOf<Any>(ProfilesKey).apply { if (quickConnectFirst) add(PasswordKey(null, quickConnect = true)) }
    }
    LaunchedEffect(server.id) { if (quickConnectFirst) onQuickConnectOpened() }
    val brand = server.seedy?.name ?: "Seedy"
    NavDisplay(
        backStack = stack,
        onBack = { stack.removeLastOrNull() },
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        transitionSpec = { TvPageMotion.open },
        popTransitionSpec = { TvPageMotion.back },
        predictivePopTransitionSpec = { TvPageMotion.back },
        entryProvider = entryProvider {
            entry<ProfilesKey> {
                val vm = viewModel { ProfilesViewModel(core, server) }
                val state by vm.state.collectAsStateWithLifecycle()
                TvProfilesScreen(
                    brand = brand,
                    state = state,
                    onProfile = { p -> vm.open(p) { stack.add(PasswordKey(p)) } },
                    onAddAccount = { stack.add(PasswordKey(null)) },
                    onQuickConnect = { stack.add(PasswordKey(null, quickConnect = true)) },
                    onChangeServer = { stack.add(AddServerKey) },
                )
            }
            entry<PasswordKey> { key ->
                // Two-step starts on "Check your phone" here: typing a code with a remote is slow.
                val vm = viewModel { PasswordViewModel(core, server, key.profile?.name, phoneFirst = true) }
                val state by vm.state.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { if (key.quickConnect) vm.startQuickConnect() }
                val second = state.second
                if (second != null) {
                    val ticking = second.mode == SecondStepState.Mode.Phone || second.waitUntil != null
                    val now by produceState(System.currentTimeMillis(), ticking) {
                        while (ticking) {
                            value = System.currentTimeMillis()
                            kotlinx.coroutines.delay(1_000)
                        }
                    }
                    TvSecondStepScreen(brand, server, key.profile, second, vm, now)
                    return@entry
                }
                // Back first leaves Quick Connect's code, then the page.
                BackHandler(enabled = state.code != null) { vm.stopQuickConnect() }
                TvPasswordScreen(
                    brand = brand,
                    server = server,
                    profile = key.profile,
                    state = state,
                    onUserName = vm::setUserName,
                    onPassword = vm::setPassword,
                    onSignIn = vm::signIn,
                    onQuickConnect = vm::startQuickConnect,
                )
            }
            entry<AddServerKey> { AddServerEntry(core, onFinderQuickConnect) }
        },
    )
}

/** Board "Android TV · Server unreachable": tries again by itself every 15 s; "Choose another server" opens the finder. */
@Composable
private fun Unreachable(core: SeedyCore, server: SavedServer, onFinderQuickConnect: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (choosing) {
        BackHandler { choosing = false }
        AddServerEntry(core, onFinderQuickConnect)
        return
    }
    // The server answers again: the session waits to open while the page says so and Medu waves.
    var answered by remember { mutableStateOf(false) }
    val welcomed = remember { CompletableDeferred<Unit>() }
    val retry = rememberRetryClock {
        core.sessions.start(answered = {
            answered = true
            welcomed.await()
        })
    }
    val saved by produceState(0, server) { value = core.sessions.offlineCount(server) }
    val scope = rememberCoroutineScope()
    TvUnreachableScreen(
        server, retryIn = if (retry.running) null else retry.left, onRetry = retry::now, onChooseServer = { choosing = true },
        answered = answered, onWelcomed = { welcomed.complete(Unit) },
        downloads = saved, onDownloads = { scope.launch { core.sessions.watchOffline(server) } },
    )
}

private data object PlacesKey

@Composable
private fun SignedIn(core: SeedyCore, session: UserSession, appVersion: String) {
    val scope = rememberCoroutineScope()
    // Pictures saved with downloads are drawn from the TV.
    val images = remember(session) { Images(session.api, core.offline::art) }
    val viewer = rememberViewer(session, images)
    val places = tvPlaces(viewer.watchlist, viewer.requests)
    val saved by core.offline.entries.collectAsStateWithLifecycle()
    val quiet = tvQuietPlaces(viewer.watchlist, downloads = saved[OfflineSync.keyOf(session)].orEmpty().isNotEmpty())
    var place by rememberSaveable { mutableStateOf(TvPlace.Home) }
    val stack = remember(session) { mutableStateListOf<Any>(PlacesKey) }
    val nav = remember(stack) { TvNav(stack) }
    // Kept while this profile is open, not by the activity: the next profile would get this one's Home.
    val home = viewModel(rememberViewModelStoreOwner()) { HomeViewModel(session) }
    // Phones can control the TV while Seedy is in front (the phone's "Remote for a TV").
    val context = LocalContext.current
    val activity = LocalActivity.current
    val focusManager = LocalFocusManager.current
    val screen = remember(session) { TvScreen(ScreenReceiver(context, session)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(screen) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { screen.receiver.run() } }
    LaunchedEffect(screen) {
        screen.receiver.commands.collect { c ->
            // Back to the rail's places: Home, Search and typing land there.
            val toPlaces = { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
            when (c) {
                is ScreenCommand.Key -> (activity as? ComponentActivity)?.let { press(it, c.code, focusManager::moveFocus) }
                ScreenCommand.Home -> { toPlaces(); place = TvPlace.Home }
                ScreenCommand.Search -> { toPlaces(); place = TvPlace.Search }
                is ScreenCommand.Text -> {
                    if (stack.size > 1 || place != TvPlace.Search) { toPlaces(); place = TvPlace.Search }
                    screen.text.value = c.text
                }
                is ScreenCommand.Show -> nav.go(TvRoute.Details(c.id))
                is ScreenCommand.Play -> {
                    // A new title replaces the one playing.
                    if (stack.lastOrNull() is TvRoute.Player) stack.removeAt(stack.lastIndex)
                    nav.go(TvRoute.Player(c.ids.first(), c.startTicks))
                }
                is ScreenCommand.Message -> activity?.let { showMessage(it, c.text) }
                else -> screen.player?.invoke(c)
            }
        }
    }
    // A card from the home screen's Continue watching row: it plays (from where it was left), over Home.
    LaunchedEffect(session) {
        WatchNextLinks.pending.collect { l ->
            if (l == null || l.server != session.server.id || l.user != session.account.userId) return@collect
            WatchNextLinks.clear()
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            place = TvPlace.Home
            nav.go(TvRoute.Player(l.itemId))
        }
    }
    // Downloads pick up, Smart Download runs, and a lost connection opens what's saved (not during a video).
    val inPlayer by rememberUpdatedState(stack.lastOrNull() is TvRoute.Player)
    LaunchedEffect(session) { OfflineWatch.run(context, core, session) { inPlayer } }
    // What this device can play, looked up once Home is done, so the first Play doesn't wait for it.
    LaunchedEffect(Unit) {
        delay(3_000)
        CapabilitiesCache.warm(context)
    }
        CompositionLocalProvider(LocalViewer provides viewer, LocalSession provides session, LocalCore provides core, LocalTvNav provides nav, LocalTvScreen provides screen) {
        Box(Modifier.fillMaxSize()) {
            NavDisplay(
                backStack = stack,
                onBack = { nav.back() },
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
                transitionSpec = { TvPageMotion.open },
                popTransitionSpec = { TvPageMotion.back },
                predictivePopTransitionSpec = { TvPageMotion.back },
                entryProvider = entryProvider {
                    entry<PlacesKey> {
                        // Back on a place other than Home goes Home first.
                        BackHandler(enabled = place != TvPlace.Home) { place = TvPlace.Home }
                        // A place's dialogs are drawn over the rail too.
                        val overlay = remember { OverlayHost() }
                        val quick = remember { TvQuickMenu() }
                        val landing = remember { TvLanding() }
                        var rested by remember { mutableStateOf<TvPlace?>(null) }
                        rested?.let { WarmPlace(it, home) }
                        Box(Modifier.fillMaxSize()) {
                            TvLandingSpot(landing)
                            CompositionLocalProvider(LocalOverlayHost provides overlay, LocalTvQuickMenu provides quick) {
                                when (place) {
                                    TvPlace.Home -> {
                                        val state by home.state.collectAsStateWithLifecycle()
                                        TvHomeScreen(
                                            state, onOpen = nav::open, onPlay = nav::play, onSeerr = { nav.openSeerr(it.mediaType, it.tmdbId, it.jellyfinItemId) },
                                            onFinish = home::finishWatching,
                                            onWrapped = { nav.go(TvRoute.Wrapped(it)) },
                                        )
                                    }
                                    TvPlace.Search -> TvSearchPlace()
                                    TvPlace.Movies -> LibraryPlace(home, CollectionType.MOVIES)
                                    TvPlace.Shows -> LibraryPlace(home, CollectionType.TVSHOWS)
                                    TvPlace.LiveTv -> TvLiveTvPlace()
                                    TvPlace.Watchlist -> TvWatchlistPlace()
                                    TvPlace.Favorites -> TvFavoritesPlace()
                                    TvPlace.Requests -> TvRequestsPlace(onSearch = { place = TvPlace.Search })
                                    TvPlace.Downloads -> TvDownloadsPlace(session, onOpen = nav::open, onSettings = { nav.go(TvRoute.Settings) })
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
                                onRest = { rested = it },
                            )
                            // A poster's short menu (hold OK) goes over the rail too.
                            CompositionLocalProvider(LocalOverlayHost provides overlay) { TvQuickMenuHost(quick, start = RailInset) }
                            overlay.content?.invoke()
                        }
                    }
                    entry<TvRoute.Details> { WithQuickMenu { TvDetailsRoute(it.id, it.known) } }
                    entry<TvRoute.Library> { WithQuickMenu { TvLibraryRoute(it.id, it.known) } }
                    entry<TvRoute.Player> { TvPlayerRoute(it.id, it.startTicks, it.known) }
                    entry<TvRoute.Settings> { TvSettingsRoute(appVersion, onPlace = { place = it; nav.back() }) }
                    entry<TvRoute.SeerrTitle> { TvSeerrTitleRoute(it.mediaType, it.tmdbId) }
                    entry<TvRoute.Wrapped> { io.github.arkmind.seedy.tv.wrapped.TvWrappedRoute(it.year) }
                    entry<TvRoute.Downloads> {
                        val overlay = remember { OverlayHost() }
                        Box(Modifier.fillMaxSize()) {
                            CompositionLocalProvider(LocalOverlayHost provides overlay) {
                                TvDownloadsPlace(session, onOpen = nav::open, onSettings = { nav.go(TvRoute.Settings) }, start = 96.bp)
                            }
                            overlay.content?.invoke()
                        }
                    }
                },
            )
            // Board "Android TV · Update ready": a newer Seedy, offered over the places (never over a page, nor on a return
            // to the player, nor while a Continue watching card is about to play; over Settings when asked from there).
            val card by WatchNextLinks.pending.collectAsState()
            val allowed = rememberUpdateAllowed(atTop = stack.size == 1, inPlayer = stack.lastOrNull() is TvRoute.Player)
            TvUpdatePrompt(visible = AppUpdates.asked || (allowed && card == null), brand = session.server.seedy?.name ?: "Seedy")
            // Back from offline: what the server got from this TV.
            TvBackOnlineNote(Modifier.align(Alignment.BottomCenter).padding(bottom = 56.bp))
        }
    }
}

/** A page whose posters open their short menu when OK is held (More like this, a library), drawn over it. */
@Composable
private fun WithQuickMenu(content: @Composable () -> Unit) {
    val quick = remember { TvQuickMenu() }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTvQuickMenu provides quick, content = content)
        TvQuickMenuHost(quick, start = 96.bp)
    }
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
