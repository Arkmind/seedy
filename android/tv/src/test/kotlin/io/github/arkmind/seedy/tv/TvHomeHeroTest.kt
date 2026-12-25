package io.github.arkmind.seedy.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.tv.home.TvHomeScreen
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The home's hero describes the card the remote is on. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvHomeHeroTest {
    @get:Rule val compose = createComposeRule()

    private fun home(title: String, about: String) = HomeViewModel.State(
        loading = false, hasHero = false,
        rows = listOf(HomeViewModel.Row(HomeRow("nextup", "nextup"), title, listOf(Samples.thePass, Samples.paperLanterns.copy(overview = about)))),
    )

    /** The language changed: the same titles come again in it, the remote staying where it is. */
    @Test
    fun itFollowsItsCardWhenTheTitlesComeAgain() {
        var state by mutableStateOf(home("Next up", "A night on the river."))
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme { CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky")) { TvHomeScreen(state, onOpen = {}) } }
        }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onAllNodesWithText("A night on the river.").assertCountEquals(1)

        state = home("À suivre", "Une nuit sur le fleuve.")
        // The hero waits for the remote to rest before it changes.
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onAllNodesWithText("Une nuit sur le fleuve.").assertCountEquals(1)
        compose.onAllNodesWithText("A night on the river.").assertCountEquals(0)
    }
}
