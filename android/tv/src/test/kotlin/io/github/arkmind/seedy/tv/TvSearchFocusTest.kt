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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.arkmind.seedy.core.feature.SearchViewModel
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.i18n.Lang
import io.github.arkmind.seedy.core.seedy.SeerrItem
import io.github.arkmind.seedy.tv.search.TvLetters
import io.github.arkmind.seedy.tv.search.TvSearchActions
import io.github.arkmind.seedy.tv.search.TvSearchScreen
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.tv.shell.tvPlaces
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Search with the remote: around the keyboard, to the results and back, and to Seerr's posters, never to the rail. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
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
                        TvSearchScreen(state, TvSearchActions(
                            onText = { state = state.copy(text = it) },
                            onEdit = { edit -> state = state.copy(text = edit(state.text)) },
                            onSeerr = { state = state.copy(seerr = SearchViewModel.Seerr()) },
                        ))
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
        assertOn("q")
        assertRailClosed()
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertOn(label: String) = compose.onNode((hasText(label) or hasContentDescription(label)) and hasClickAction()).assertIsFocused()

    @Test
    fun upFromSpaceGoesBackToTheKeyLeft() {
        open(TvBrowseSamples.search)
        assertOn("q")
        press(Key.DirectionDown)
        press(Key.DirectionRight, 6)
        assertOn("j")
        press(Key.DirectionDown)
        assertOn("m")
        press(Key.DirectionDown)
        assertOn("Space")
        press(Key.DirectionDown)
        assertOn("Space")
        press(Key.DirectionUp)
        assertOn("m")
        press(Key.DirectionRight, 2)
        assertOn("Delete")
        press(Key.DirectionUp)
        assertOn("l")
    }

    @Test
    fun symbolsKeepTheRemoteOnThePageKey() {
        open(TvBrowseSamples.search)
        press(Key.DirectionDown, 3)
        assertOn("Numbers and symbols")
        press(Key.DirectionCenter)
        assertOn("Letters")
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertOn("More symbols")
        compose.onNode(hasText("é") and hasClickAction()).assertExists()
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertOn("Numbers and symbols")
        compose.onNode(hasText("a") and hasClickAction()).assertExists()
    }

    @Test
    fun typing() {
        open(TvBrowseSamples.search.copy(text = ""))
        // Space first types nothing.
        press(Key.Spacebar)
        press(Key.DirectionCenter)
        press(Key.N)
        press(Key.Spacebar)
        press(Key.Eight)
        press(Key.Backspace)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        compose.runOnIdle { org.junit.Assert.assertEquals("qn w", state.text) }
        assertOn("w")
    }

    /** Lower than the keyboard only the rail is level with the results: Left still goes back to the key last used. */
    @Test
    fun leftFromTheResults() {
        open(TvBrowseSamples.search.copy(seerr = null))
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        assertOn("s")
        compose.onNode(hasText("on Seerr", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionLeft)
        assertOn("s")
        assertRailClosed()
    }

    @Test
    fun nothingFoundThereAndBack() {
        open(TvBrowseSamples.searchMoonf)
        press(Key.DirectionRight, 9)
        assertOn("p")
        press(Key.DirectionRight)
        assertOn("Request it on Seerr")
        press(Key.DirectionRight)
        assertOn("Clear search")
        press(Key.DirectionLeft, 2)
        assertOn("p")
        press(Key.DirectionRight, 2)
        press(Key.DirectionCenter)
        compose.runOnIdle { org.junit.Assert.assertEquals("", state.text) }
        assertOn("p")
        assertRailClosed()
    }

    /** The genres leave the page as the search starts: the remote waits on the keyboard, not on the rail. */
    @Test
    fun aGenrePicked() {
        open(SearchViewModel.State(genres = listOf("Drama", "Comedy")))
        val genre = compose.onNode(hasText("Comedy") and hasClickAction())
        genre.performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionCenter)
        compose.runOnIdle { org.junit.Assert.assertEquals("Comedy", state.text) }
        assertRailClosed()
        press(Key.DirectionDown)
        assertRailClosed()
        assertOn("a")
    }

    @Test
    fun leftFromTheKeyboardOpensTheRail() {
        open(TvBrowseSamples.search)
        press(Key.DirectionLeft)
        compose.onNodeWithText("Switch profile").assertExists()
    }

    @After fun english() = I18n.load(RuntimeEnvironment.getApplication(), Lang.En)

    @Test
    fun frenchLetters() {
        I18n.load(RuntimeEnvironment.getApplication(), Lang.Fr)
        open(TvBrowseSamples.search)
        assertOn("a")
        press(Key.DirectionRight)
        assertOn("z")
        press(Key.DirectionLeft)
        press(Key.DirectionDown)
        assertOn("q")
        press(Key.DirectionDown, 2)
        assertOn("Chiffres et symboles")
        press(Key.DirectionRight)
        assertOn("Effacer")
    }

    @Test
    fun everyLetterHasAKey() {
        for (l in TvLetters.entries) org.junit.Assert.assertEquals(l.name, (('a'..'z') + listOf('\'', '-')).toSet(), l.keys.toSet())
    }
}
