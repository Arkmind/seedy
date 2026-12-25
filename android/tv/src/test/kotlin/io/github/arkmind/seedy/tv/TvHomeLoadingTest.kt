package io.github.arkmind.seedy.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.tv.home.TvHomeScreen
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.jellyfin.sdk.model.api.BaseItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The home filling in: whatever order the titles come in, nothing on screen moves. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvHomeLoadingTest {
    @get:Rule val compose = createComposeRule()

    private var state by mutableStateOf(HomeViewModel.State())
    private val titles = listOf(Samples.thePass, Samples.paperLanterns, Samples.glassHarbor)

    private fun open() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme { CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky", requests = true)) { TvHomeScreen(state, onOpen = {}) } }
        }
        frames(3)
        state = HomeViewModel.State(loading = false, hasHero = false, rows = (1..4).map { HomeViewModel.Row(HomeRow("because$it", "because"), "Row $it") })
        frames(3)
    }

    private fun fill(row: Int, items: List<BaseItemDto>) {
        state = state.copy(rows = state.rows.map { if (it.title == "Row $row") it.copy(items = items) else it })
    }

    /** Where [row]'s name is on each of the next [count] frames (null: not shown). */
    private fun frames(count: Int, row: Int = 1): List<Float?> = (0 until count).map {
        compose.mainClock.advanceTimeByFrame()
        compose.onAllNodesWithText("Row $row").fetchSemanticsNodes(false).lastOrNull()?.positionInRoot?.y
    }

    private fun assertStill(name: String, path: List<Float?>) {
        val seen = path.dropWhile { it == null }
        assertTrue("$name is there: $path", seen.isNotEmpty())
        assertTrue("$name stays put: $path", seen.all { it != null && kotlin.math.abs(it - seen.first()!!) <= 1f })
    }

    @Test
    fun rowsComeInWhereTheyStay() {
        open()
        fill(2, titles)
        assertTrue("a row waits for the one above it", frames(10, 2).all { it == null })
        fill(1, titles)
        // The remote lands on the first card meanwhile, which is larger under it.
        val first = mutableListOf<Float?>()
        val second = mutableListOf<Float?>()
        repeat(50) {
            compose.mainClock.advanceTimeByFrame()
            for ((row, path) in listOf(1 to first, 2 to second)) path += compose.onAllNodesWithText("Row $row").fetchSemanticsNodes(false).lastOrNull()?.positionInRoot?.y
        }
        assertStill("row 1", first)
        assertStill("row 2", second)
    }

    @Test
    fun anEmptyRowGoesUnseen() {
        open()
        fill(2, titles)
        frames(5)
        fill(1, emptyList())
        assertTrue("row 1 is never named", frames(3, 1).all { it == null })
        assertStill("row 2", frames(50, 2))
    }

    @Test
    fun aRowThatTakesLongDoesNotHoldTheOthers() {
        open()
        fill(1, titles)
        fill(3, titles)
        assertNull("row 3 waits for row 2", frames(20, 3).last())
        // Three rows don't fit: bring the third one in view by dropping the first.
        fill(1, emptyList())
        frames(90)
        assertNotNull("row 3 shows without it", frames(5, 3).last())
        assertEquals(null, frames(1, 2).last())
    }
}
