package io.github.arkmind.seedy.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.arkmind.seedy.player.PlayerClock
import io.github.arkmind.seedy.player.PlayerState
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.player.SkipAlone
import io.github.arkmind.seedy.tv.player.SkipAloneMs
import io.github.arkmind.seedy.tv.player.TvPlayerActions
import io.github.arkmind.seedy.tv.player.TvPlayerFocus
import io.github.arkmind.seedy.tv.player.TvPlayerScreen
import io.github.arkmind.seedy.tv.player.rememberSkipAlone
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import org.jellyfin.sdk.model.api.MediaSegmentDto
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/** Skip intro without the controls: up by itself with the remote on it, for a few seconds, once. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvSkipAloneTest {
    @get:Rule val compose = createComposeRule()

    private fun segment(type: MediaSegmentType) =
        MediaSegmentDto(id = UUID.randomUUID(), itemId = Samples.thePass.id, type = type, startTicks = 0, endTicks = 900_000_000)

    private val intro = segment(MediaSegmentType.INTRO)
    private val recap = segment(MediaSegmentType.RECAP)

    private var state by mutableStateOf(PlayerState(item = Samples.thePass, loading = false, playing = true, lines = listOf("We won't make the pass before dark.")))
    private var controls by mutableStateOf(false)
    private var skips = 0
    private var pauses = 0
    private lateinit var alone: SkipAlone

    private fun open() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            val focus = remember { TvPlayerFocus() }
            val skipAlone = rememberSkipAlone(state.skip?.id, state.playing, free = !controls)
            SideEffect { alone = skipAlone }
            LaunchedEffect(skipAlone.up, controls) { if (skipAlone.up || (controls && state.skip != null)) focus.skip.focusSoon() }
            SeedyTheme {
                // Focusable, as the player around it is.
                Box(Modifier.fillMaxSize().focusable()) {
                    TvPlayerScreen(
                        state = state, time = { PlayerClock(108_000, 3_130_000) }, controls = controls, seekBack = 10, seekForward = 30,
                        actions = TvPlayerActions({ pauses++ }, {}, { skips++ }, {}, {}, {}), focus = focus,
                        video = { Box(Modifier.fillMaxSize().background(Color(0xFF1A232E))) }, now = { java.time.LocalTime.of(21, 51) },
                        skipAlone = skipAlone.up,
                    )
                }
            }
        }
        pass(100)
    }

    /** Lets [ms] go by (the button leaves with time, so it can't be left to run until idle). */
    private fun pass(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        // What changed at the end of it shows a frame or two later.
        repeat(3) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }
    }

    private fun button(label: String = "Skip intro") = compose.onNode(hasText(label) and hasClickAction())

    @Test
    fun comesUpWithTheRemoteOnItAndLeaves() {
        open()
        button().assertDoesNotExist()
        state = state.copy(skip = intro)
        pass(200)
        button().assertIsDisplayed().assertIsFocused()
        compose.onRoot().captureRoboImage("src/test/screenshots/TVPlayerSkipAlone.png")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        pass(100)
        assertEquals(1, skips)
        pass(SkipAloneMs - 1_000)
        button().assertIsDisplayed()
        pass(1_000)
        button().assertDoesNotExist()
    }

    /** The controls came up while it was there, or it was put away: it's theirs from then on. */
    @Test
    fun comesUpOnce() {
        state = state.copy(skip = intro)
        open()
        button().assertIsDisplayed()
        controls = true
        pass(200)
        button().assertIsDisplayed()
        controls = false
        pass(200)
        button().assertDoesNotExist()
        // The next thing to skip has its own turn, right after this one too.
        state = state.copy(skip = recap)
        pass(200)
        button("Skip recap").assertIsDisplayed().assertIsFocused()
        state = state.copy(skip = intro)
        pass(200)
        button().assertIsDisplayed().assertIsFocused()
        compose.runOnIdle { alone.putAway() }
        pass(200)
        button().assertDoesNotExist()
        // Back into it later.
        state = state.copy(skip = null)
        pass(200)
        state = state.copy(skip = intro)
        pass(200)
        button().assertIsDisplayed()
    }

    @Test
    fun waitsWhilePaused() {
        state = state.copy(skip = intro, playing = false)
        open()
        pass(SkipAloneMs * 3)
        button().assertIsDisplayed()
        state = state.copy(playing = true)
        pass(SkipAloneMs - 500)
        button().assertIsDisplayed()
        pass(1_000)
        button().assertDoesNotExist()
    }

    /** It has its turn once the controls it began under fade, and doesn't move between the two. */
    @Test
    fun followsTheControls() {
        controls = true
        state = state.copy(skip = intro)
        open()
        val under = button().getUnclippedBoundsInRoot()
        pass(5_000)
        controls = false
        pass(200)
        button().assertIsFocused()
        val own = button().getUnclippedBoundsInRoot()
        assertEquals(under.right.value, own.right.value, 1f)
        assertEquals("bottom: ${under.bottom} with the controls, ${own.bottom} alone", under.bottom.value, own.bottom.value, 1.dp.value)
    }

    /** The intro ends (or Left goes back before it) with the remote on Skip, in the controls: OK pauses from then on. */
    @Test
    fun leavesTheRemoteToPause() {
        controls = true
        state = state.copy(skip = intro)
        open()
        button().assertIsFocused()
        state = state.copy(skip = null)
        pass(200)
        button().assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        pass(100)
        assertEquals(1, pauses)
    }
}
