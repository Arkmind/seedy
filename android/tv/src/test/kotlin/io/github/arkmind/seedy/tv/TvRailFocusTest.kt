package io.github.arkmind.seedy.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.github.arkmind.seedy.core.feature.FavoritesViewModel
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.feature.WatchlistViewModel
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.tv.favorites.TvFavoritesScreen
import io.github.arkmind.seedy.tv.home.TvHomeScreen
import io.github.arkmind.seedy.tv.requests.TvRequestsActions
import io.github.arkmind.seedy.tv.requests.TvRequestsScreen
import io.github.arkmind.seedy.tv.shell.TvLanding
import io.github.arkmind.seedy.tv.shell.TvLandingSpot
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.tv.shell.homeGroup
import io.github.arkmind.seedy.tv.shell.tvPlaces
import io.github.arkmind.seedy.tv.watchlist.TvWatchlistScreen
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Left opens the rail on the place in use; Right, or OK on that place, goes back into its page. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvRailFocusTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var focus: FocusManager

    private fun open(place: TvPlace, watchlist: Boolean = false, page: @Composable () -> Unit) {
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            focus = LocalFocusManager.current
            SeedyTheme {
                CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true)) {
                    Box(Modifier.fillMaxSize()) {
                        page()
                        TvRail(tvPlaces(watchlist, requests = true), place, onPlace = {}, onProfile = {}, onSettings = {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun move(direction: FocusDirection) {
        compose.runOnIdle { focus.moveFocus(direction) }
        compose.waitForIdle()
    }

    /** The rail names its places only while the remote is on it. */
    private fun assertInPage() {
        compose.onNodeWithText("Switch profile").assertDoesNotExist()
        compose.onNode(isFocused()).assertExists()
    }

    private fun assertOnRail() {
        compose.onNodeWithText("Switch profile").assertExists()
    }

    private fun leavesAndComesBack(place: TvPlace) {
        assertInPage()
        move(FocusDirection.Left)
        assertOnRail()
        move(FocusDirection.Right)
        assertInPage()
        move(FocusDirection.Left)
        assertOnRail()
        // The page's title may say the same: the rail's is the one in focus.
        compose.onNode(hasText(place.label) and hasClickAction() and isFocused()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertInPage()
    }

    private val homeRows = HomeViewModel.State(
        loading = false, hasHero = false,
        rows = (1..3).map { HomeViewModel.Row(HomeRow("because$it", "because"), "Row $it", listOf(Samples.thePass, Samples.paperLanterns)) },
    )

    /** Home is a group of its own, kept behind the other pages: the menu still leads into it, unless it's closed. */
    @Test
    fun home() {
        val page = FocusRequester()
        var closed by mutableStateOf(false)
        open(TvPlace.Home) { Box(Modifier.fillMaxSize().homeGroup(page) { !closed }) { TvHomeScreen(homeRows, onOpen = {}) } }
        leavesAndComesBack(TvPlace.Home)
        move(FocusDirection.Left)
        closed = true
        move(FocusDirection.Right)
        assertOnRail()
    }

    @Test
    fun requests() {
        open(TvPlace.Requests) { TvRequestsScreen(TvRequestsSamples.requests, TvRequestsActions(), today = TvRequestsSamples.today) }
        leavesAndComesBack(TvPlace.Requests)
    }

    @Test
    fun favorites() {
        open(TvPlace.Favorites) { TvFavoritesScreen(TvBrowseSamples.favorites, onShow = {}, onOpen = {}) }
        leavesAndComesBack(TvPlace.Favorites)
    }

    @Test
    fun noFavorites() {
        open(TvPlace.Favorites) { TvFavoritesScreen(FavoritesViewModel.State(loading = false), onShow = {}, onOpen = {}) }
        leavesAndComesBack(TvPlace.Favorites)
    }

    @Test
    fun emptyWatchlist() {
        open(TvPlace.Watchlist, watchlist = true) { TvWatchlistScreen(WatchlistViewModel.State(loading = false), onShow = {}, onOpen = {}, onTitle = {}) }
        leavesAndComesBack(TvPlace.Watchlist)
    }

    /** Another place chosen: the menu closes with the page still loading, and its first title gets the remote once there. */
    @Test
    fun choosingAPlaceClosesTheMenuAtOnce() {
        var place by mutableStateOf(TvPlace.Requests)
        var favorites by mutableStateOf(FavoritesViewModel.State())
        val rested = mutableListOf<TvPlace>()
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            focus = LocalFocusManager.current
            SeedyTheme {
                CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true)) {
                    val landing = remember { TvLanding() }
                    Box(Modifier.fillMaxSize()) {
                        TvLandingSpot(landing)
                        if (place == TvPlace.Favorites) TvFavoritesScreen(favorites, onShow = {}, onOpen = {})
                        else TvRequestsScreen(TvRequestsSamples.requests, TvRequestsActions(), today = TvRequestsSamples.today)
                        TvRail(tvPlaces(watchlist = false, requests = true), place, onPlace = { place = it }, onProfile = {}, onSettings = {}, landing = landing, onRest = { rested += it })
                    }
                }
            }
        }
        compose.waitForIdle()
        move(FocusDirection.Left)
        assertOnRail()
        move(FocusDirection.Up)
        compose.mainClock.advanceTimeBy(200)
        assertEquals("it starts loading as the remote rests on it", TvPlace.Favorites, rested.last())
        compose.onNode(hasText("Favorites") and hasClickAction() and isFocused()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertInPage()
        // Left still opens the menu meanwhile, and OK on the place goes back.
        move(FocusDirection.Left)
        assertOnRail()
        move(FocusDirection.Right)
        favorites = TvBrowseSamples.favorites
        compose.waitForIdle()
        assertInPage()
        compose.onNode(hasClickAction() and isFocused()).assertExists()
    }
}
