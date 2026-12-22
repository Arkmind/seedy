package io.github.arkmind.seedy.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.arkmind.seedy.core.settings.StillWatchingRules
import io.github.arkmind.seedy.tv.library.TvFilterPanel
import io.github.arkmind.seedy.tv.library.TvLibraryActions
import io.github.arkmind.seedy.tv.library.TvLibraryScreen
import io.github.arkmind.seedy.tv.settings.TvStillWatchingRow
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.tv.shell.tvPlaces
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

/** Left closes a side panel, as Back does. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvSidePanelTest {
    @get:Rule val compose = createComposeRule()

    private fun show(page: @Composable () -> Unit) {
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme {
                CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true)) {
                    Box(Modifier.fillMaxSize()) { page() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun leftLeavesTheFilters() {
        var open by mutableStateOf(false)
        show {
            TvLibraryScreen(TvBrowseSamples.moviesLibrary, TvLibraryActions(onFilters = { open = true }), panel = if (open) "filters" else null)
            TvRail(tvPlaces(watchlist = false, requests = true), TvPlace.Movies, onPlace = {}, onProfile = {}, onSettings = {})
            if (open) TvFilterPanel(TvBrowseSamples.moviesLibrary, onChange = {}, onDismiss = { open = false })
        }
        val filters = compose.onNode(hasText("Filters") and hasClickAction())
        filters.performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionCenter)
        compose.onNode(hasText("Clear all") and hasClickAction()).assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionLeft)
        compose.onNodeWithText("Clear all").assertDoesNotExist()
        // Back on the button that opened it, the rail still closed.
        filters.assertIsFocused()
        compose.onNodeWithText("Switch profile").assertDoesNotExist()
    }

    /** Left changes a rule's count there: the panel stays. */
    @Test
    fun leftStillChangesACount() {
        var rules by mutableStateOf(StillWatchingRules(episodes = 3))
        show { TvStillWatchingRow(rules, onChange = { rules = it }) }
        compose.onNode(hasText("Asks when any rule you pick is met") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        press(Key.DirectionLeft)
        assertEquals(2, rules.episodes)
        // At the lowest count too.
        press(Key.DirectionLeft)
        assertEquals(2, rules.episodes)
        compose.onNodeWithText("After episodes in a row").assertExists()
    }
}
