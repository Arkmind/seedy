package io.github.arkmind.seedy.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.feature.RequestsViewModel
import io.github.arkmind.seedy.core.requests.TitlesKind
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.tv.home.TvHomeScreen
import io.github.arkmind.seedy.tv.requests.TvRequestsActions
import io.github.arkmind.seedy.tv.requests.TvRequestsScreen
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** From row to row on the home: one even movement. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvHomeScrollTest {
    @get:Rule val compose = createComposeRule()

    private fun home() {
        val items = listOf(Samples.thePass, Samples.paperLanterns, Samples.glassHarbor)
        val state = HomeViewModel.State(loading = false, hasHero = false, rows = (1..6).map { HomeViewModel.Row(HomeRow("because$it", "because"), "Row $it", items) })
        show { TvHomeScreen(state, onOpen = {}) }
    }

    private fun show(page: @Composable () -> Unit) {
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme { CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true), content = page) }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun top(row: Int) = top("Row $row")
    private fun top(title: String) = compose.onAllNodesWithText(title).fetchSemanticsNodes(false).lastOrNull()?.positionInRoot?.y

    /** Where [row]'s title is on each frame, Down being pressed at the start of the frames [presses]. */
    private fun path(row: Int, frames: Int, vararg presses: Int): List<Float> = (0 until frames).mapNotNull { f ->
        if (f in presses) compose.onRoot().performKeyInput { pressKey(Key.DirectionDown, 1) }
        compose.mainClock.advanceTimeByFrame()
        top(row)
    }

    /** The rows change height on the way (the card in use is taller): the list used to go too far, stop, then jump back. */
    @Test
    fun aRowGoesStraightToItsPlace() {
        home()
        val rest = top(1)!!
        for (row in 2..4) {
            val path = path(row, 60, 0)
            assertEquals("row $row stops where the first one was: $path", rest, path.last(), 1f)
            assertTrue("row $row only goes up: $path", path.zipWithNext().all { (a, b) -> b <= a + 1f })
            assertTrue("row $row goes no further than its place: $path", path.min() >= rest - 1f)
        }
    }

    /** Each press used to stop the list and start it again. */
    @Test
    fun quickPressesKeepItMoving() {
        home()
        val rest = top(1)!!
        val path = path(3, 70, 0, 9)
        val steps = path.zipWithNext { a, b -> a - b }
        // From the second press until it slows down for good.
        assertTrue("it never stands still on the way: $path", steps.subList(2, 20).all { it >= 4f })
        assertEquals("it ends in its place: $path", rest, path.last(), 1f)
    }

    /** The card in use is taller: the rows under it used to rise and fall at each press. */
    @Test
    fun theRowsUnderStayPutFromCardToCard() {
        home()
        val rest = top(2)!!
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight, 1) }
        val path = (0 until 40).mapNotNull {
            compose.mainClock.advanceTimeByFrame()
            top(2)
        }
        assertTrue("row 2 stays put: $path", path.isNotEmpty() && path.all { it == rest })
    }

    /** The Requests place's rows of posters, under a header: the list keeps 72 px above the one in use. */
    @Test
    fun requestRowsToo() {
        val posters = TvRequestsSamples.requests.rows.first().items
        val state = TvRequestsSamples.requests.copy(rows = TitlesKind.entries.map { RequestsViewModel.Row(it, posters) })
        show { TvRequestsScreen(state, TvRequestsActions(), today = TvRequestsSamples.today) }
        val path = (0 until 60).mapNotNull { f ->
            if (f == 0) compose.onRoot().performKeyInput { pressKey(Key.DirectionDown, 1) }
            compose.mainClock.advanceTimeByFrame()
            top("Upcoming movies")
        }
        assertTrue("it moved: $path", path.first() - path.last() > 100f)
        assertEquals("it stops 72 px from the top, and the ring's room: $path", 72f + 12f, path.last(), 1f)
        assertTrue("it only goes up: $path", path.zipWithNext().all { (a, b) -> b <= a + 1f })
    }
}
