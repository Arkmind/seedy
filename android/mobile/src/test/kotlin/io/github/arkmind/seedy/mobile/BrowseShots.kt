package io.github.arkmind.seedy.mobile

import io.github.arkmind.seedy.core.feature.AdvancedActions
import io.github.arkmind.seedy.mobile.player.MobileDataSheet
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.unit.dp
import io.github.arkmind.seedy.mobile.details.DetailsActions
import io.github.arkmind.seedy.mobile.details.DetailsScreen
import io.github.arkmind.seedy.mobile.favorites.FavoritesScreen
import io.github.arkmind.seedy.mobile.library.FilterSheet
import io.github.arkmind.seedy.mobile.library.LibrariesScreen
import io.github.arkmind.seedy.mobile.library.LibraryActions
import io.github.arkmind.seedy.mobile.library.LibraryScreen
import io.github.arkmind.seedy.mobile.requests.RequestsActions
import io.github.arkmind.seedy.mobile.requests.RequestsScreen
import io.github.arkmind.seedy.mobile.search.SearchActions
import io.github.arkmind.seedy.mobile.search.SearchScreen
import io.github.arkmind.seedy.mobile.parts.Tab
import io.github.arkmind.seedy.mobile.parts.TabBar
import io.github.arkmind.seedy.mobile.parts.phoneTabs
import io.github.arkmind.seedy.mobile.watchlist.WatchlistScreen
import io.github.arkmind.seedy.mobile.parts.tabBarHeight
import io.github.arkmind.seedy.mobile.seasons.RequestSeasonsContent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The tab bar as the boards draw it (Favorites, Requests); with a Seedy that keeps watchlists, Watchlist replaces Favorites. */
val BoardTabs = phoneTabs(watchlist = false, requests = true)

/** The browse screens with the boards' data, at the boards' size (390×844 at 1×). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-mdpi", sdk = [35])
class BrowseShots {
    @get:Rule val compose = createComposeRule()

    private fun shot(name: String, tab: Tab? = null, tabs: List<Tab> = BoardTabs, content: @Composable () -> Unit) {
        compose.setContent {
            SeedyTheme {
                CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true)) {
                    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
                        content()
                        if (tab != null) TabBar(tabs, tab, {}, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    fun details() = shot("AndroidDetails", Tab.Home) {
        DetailsScreen(BrowseSamples.details, DetailsActions(onMore = {}, onWatchlist = {}), canRequest = true, bottomPadding = tabBarHeight(), today = BrowseSamples.today)
    }

    /** No board (web's Series details · up to date): Play again, the next episode's day, every season checked. */
    @Test
    fun detailsUpToDate() = shot("AndroidDetailsUpToDate", Tab.Home) {
        DetailsScreen(BrowseSamples.upToDate, DetailsActions(onMore = {}), canRequest = true, bottomPadding = tabBarHeight(), today = BrowseSamples.today)
    }

    @Test
    fun requestSeasons() = shot("AndroidRequest") {
        SearchScreen(BrowseSamples.searchNothing, SearchActions(), bottomPadding = 0.dp, autofocus = false)
        RequestSeasonsContent(
            BrowseSamples.harrowgate, onToggle = {}, onToggleAll = {}, on4k = {}, advanced = AdvancedActions({}, {}, {}, {}),
            onRetry = {}, onSubmit = {}, onDismiss = {},
        )
    }

    @Test
    fun requests() = shot("AndroidRequests", Tab.Requests) {
        RequestsScreen(
            RequestsSamples.discover, RequestsActions(onOpenSeerr = {}), bottomPadding = tabBarHeight(), today = RequestsSamples.today,
            services = MediaRequestsSamples.services(io.github.arkmind.seedy.core.mediarequests.RequestService.Movies),
        )
    }

    /** No board: the details hero for a Seerr title. */
    @Test
    fun seerrTitle() = shot("AndroidSeerrTitle", Tab.Requests) {
        io.github.arkmind.seedy.mobile.requests.SeerrTitleScreen(RequestsSamples.title, canRequest = true, allow4k = true, actions = io.github.arkmind.seedy.mobile.requests.SeerrTitleActions(onOpenSeerr = {}))
    }

    @Test
    fun libraries() = shot("AndroidLibraries", Tab.Libraries) {
        LibrariesScreen(BrowseSamples.libraries, onOpen = {}, onSearch = {}, onHistory = {}, onOrder = {}, bottomPadding = tabBarHeight())
    }

    @Test
    fun library() = shot("AndroidLibrary", Tab.Libraries) {
        LibraryScreen(BrowseSamples.moviesLibrary, LibraryActions(), bottomPadding = tabBarHeight())
    }

    @Test
    fun searchEmpty() = shot("AndroidSearchEmpty") {
        SearchScreen(BrowseSamples.searchMoonfall, SearchActions(), bottomPadding = 0.dp)
    }

    @Test
    fun search() = shot("AndroidSearch") {
        SearchScreen(BrowseSamples.search, SearchActions(), bottomPadding = 0.dp)
    }

    /** No board: the series page without seasons. */
    @Test
    fun movieDetails() = shot("AndroidMovieDetails") {
        DetailsScreen(BrowseSamples.movieDetails, DetailsActions(onMore = {}), canRequest = true, bottomPadding = 0.dp, today = BrowseSamples.today)
    }

    /** No board (web's Movie details · watched): the Watched chip, Play again, Watched and Favorite on. */
    @Test
    fun movieWatched() = shot("AndroidMovieDetailsWatched") {
        DetailsScreen(BrowseSamples.movieWatched, DetailsActions(onMore = {}), canRequest = true, bottomPadding = 0.dp, today = BrowseSamples.today)
    }

    /** No board: the library's Filters sheet, in Request seasons' frame. */
    @Test
    fun filters() = shot("AndroidFilters") {
        LibraryScreen(BrowseSamples.moviesLibrary, LibraryActions(), bottomPadding = 0.dp)
        FilterSheet(BrowseSamples.moviesLibrary.copy(options = BrowseSamples.filterOptions), count = { 12 }, onApply = {}, onDismiss = {})
    }

    @Test
    fun mobileData() = shot("AndroidMobileData") {
        Box(Modifier.fillMaxSize()) {
            DetailsScreen(BrowseSamples.details, DetailsActions(onMore = {}), canRequest = true, bottomPadding = tabBarHeight())
            TabBar(BoardTabs, Tab.Home, {}, Modifier.align(Alignment.BottomCenter))
            MobileDataSheet(
                Samples.thePass.id, io.github.arkmind.seedy.core.data.DeviceSettings(qualityMobile = 2_000_000), { _, _ -> }, {}, item = Samples.thePass,
            )
        }
    }

    @Test
    fun favorites() = shot("AndroidFavorites", Tab.Favorites) {
        FavoritesScreen(BrowseSamples.favorites, onShow = {}, onOpen = {}, onSearch = {}, bottomPadding = tabBarHeight())
    }

    /** No board: the Favorites tab's layout, with a title from Requests that isn't on the server yet. */
    @Test
    fun watchlist() = shot("AndroidWatchlist", Tab.Watchlist, phoneTabs(watchlist = true, requests = true)) {
        WatchlistScreen(BrowseSamples.watchlist, onShow = {}, onOpen = {}, onTitle = {}, onSearch = {}, onRetry = {}, bottomPadding = tabBarHeight())
    }
}
