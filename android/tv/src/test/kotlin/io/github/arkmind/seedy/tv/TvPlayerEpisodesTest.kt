package io.github.arkmind.seedy.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.arkmind.seedy.player.PlayerClock
import io.github.arkmind.seedy.player.PlayerState
import io.github.arkmind.seedy.tv.player.TvEpisodesPanel
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import org.jellyfin.sdk.model.api.BaseItemDto
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/** The player's episode list: it opens on the playing episode and keeps its height as the remote moves. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvPlayerEpisodesTest {
    @get:Rule val compose = createComposeRule()

    private fun id(name: String): UUID = UUID.nameUUIDFromBytes(name.toByteArray())

    private val seasons = (1..2).map { Samples.northbound.copy(id = id("Season $it"), name = "Season $it") }

    private fun season(n: Int): List<BaseItemDto> = (1..12).map {
        Samples.thePass.copy(id = id("S$n E$it"), name = "S$n E$it", parentIndexNumber = n, indexNumber = it, seasonId = seasons[n - 1].id, overview = "Summary of S$n E$it")
    }

    private var state by mutableStateOf(PlayerState())
    private var seasonId by mutableStateOf<UUID?>(null)
    private var episodes by mutableStateOf<List<BaseItemDto>>(emptyList())

    private fun open(playing: BaseItemDto, list: List<BaseItemDto>) {
        state = PlayerState(item = playing, seasons = seasons, episodes = list)
        seasonId = playing.seasonId
        episodes = list
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme {
                // Focusable, as the player around the panel is.
                Box(Modifier.fillMaxSize().focusable()) {
                    TvEpisodesPanel(state, { PlayerClock() }, seasonId, episodes, onSeason = { seasonId = it.id; episodes = season(seasons.indexOf(it) + 1) }, onEpisode = {})
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun card(season: Int, n: Int) = compose.onNode(hasText("$n · S$season E$n") and hasClickAction())

    private fun sizeOf(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().let { it.right - it.left to it.bottom - it.top }

    @Test
    fun opensOnThePlayingEpisode() {
        val list = season(1)
        open(list[8], list)
        card(1, 9).assertIsFocused().assertIsDisplayed()
        // The one before it shows too, so the row reads as part of a season.
        card(1, 8).assertIsDisplayed()
    }

    /** The panel can open before the show's episodes have loaded. */
    @Test
    fun goesToThePlayingEpisodeOnceTheListLoads() {
        val list = season(1)
        open(list[8], emptyList())
        compose.runOnIdle { episodes = list }
        compose.waitForIdle()
        card(1, 9).assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun anotherSeasonStartsAtItsFirstEpisode() {
        val list = season(1)
        open(list[8], list)
        val tab = compose.onNode(hasText("Season 2") and hasClickAction())
        tab.performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionCenter)
        // The remote stays on the tab it pressed.
        tab.assertIsFocused()
        card(2, 1).assertIsDisplayed()
    }

    @Test
    fun keepsItsHeightAsTheRemoteMoves() {
        val list = season(1)
        open(list[2], list)
        compose.onNodeWithText("Summary of S1 E3").assertDoesNotExist()
        // The season's tab, above the row, doesn't move at any moment of the change.
        val tab = compose.onNode(hasText("Season 1") and hasClickAction())
        val before = tab.getUnclippedBoundsInRoot()
        val resting = sizeOf(card(1, 2))
        compose.mainClock.autoAdvance = false
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            assertEquals(before, tab.getUnclippedBoundsInRoot())
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        card(1, 4).assertIsFocused()
        assertEquals(resting, sizeOf(card(1, 3)))
        assertEquals(resting, sizeOf(card(1, 4)))
    }
}
