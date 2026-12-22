package io.github.arkmind.seedy.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.github.arkmind.seedy.core.feature.SearchViewModel
import io.github.arkmind.seedy.core.seedy.SeerrItem
import io.github.arkmind.seedy.tv.search.TvSearchActions
import io.github.arkmind.seedy.tv.search.TvSearchScreen
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.tv.shell.tvPlaces
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Asking Seerr from Search: the remote goes to the first poster, never to the rail. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvSearchFocusTest {
    @get:Rule val compose = createComposeRule()

    private val found = SearchViewModel.Seerr(loading = false, items = listOf(SeerrItem(2, "movie", "Moonfall", "2022"), SeerrItem(3, "movie", "Moonstruck", "1987")))
    private var state by mutableStateOf(TvBrowseSamples.search)

    private fun open(start: SearchViewModel.State) {
        state = start
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme {
                CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true)) {
                    Box(Modifier.fillMaxSize()) {
                        TvSearchScreen(state, TvSearchActions(onSeerr = { state = state.copy(seerr = SearchViewModel.Seerr()) }))
                        TvRail(tvPlaces(watchlist = false, requests = true), TvPlace.Search, onPlace = {}, onProfile = {}, onSettings = {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun pressSeerr() {
        val button = compose.onNode(hasText("on Seerr", substring = true) and hasClickAction())
        button.performSemanticsAction(SemanticsActions.RequestFocus)
        button.assertIsFocused()
        button.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** The rail names its places only while the remote is on it. */
    private fun assertRailClosed() = compose.onNodeWithText("Switch profile").assertDoesNotExist()

    private fun answer(seerr: SearchViewModel.Seerr) {
        state = state.copy(seerr = seerr)
        compose.waitForIdle()
    }

    @Test
    fun underTheResults() {
        open(TvBrowseSamples.search.copy(seerr = null))
        pressSeerr()
        assertRailClosed()
        answer(found)
        compose.onNode(hasText("Moonfall") and hasClickAction()).assertIsFocused()
        assertRailClosed()
    }

    @Test
    fun nothingFoundWhileSeerrIsStillAsked() {
        open(TvBrowseSamples.searchMoonf.copy(seerr = SearchViewModel.Seerr()))
        pressSeerr()
        assertRailClosed()
        answer(found)
        compose.onNode(hasText("Moonfall") and hasClickAction()).assertIsFocused()
        assertRailClosed()
    }

    @Test
    fun nothingFoundWithSeerrsAnswerIn() {
        open(TvBrowseSamples.searchMoonf.copy(seerr = found))
        pressSeerr()
        compose.onNode(hasText("Moonfall") and hasClickAction()).assertIsFocused()
        assertRailClosed()
    }

    @Test
    fun noAnswerGoesBackToTheKeyboard() {
        open(TvBrowseSamples.search.copy(seerr = null))
        pressSeerr()
        answer(SearchViewModel.Seerr(loading = false, error = true))
        compose.onNode(hasText("a") and hasClickAction()).assertIsFocused()
        assertRailClosed()
    }
}
