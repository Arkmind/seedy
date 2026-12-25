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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.arkmind.seedy.tv.player.TvUpNext
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Up next card over an episode's credits: the countdown, and the remote on its two buttons. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvUpNextTest {
    @get:Rule val compose = createComposeRule()

    private var left by mutableStateOf<Int?>(15)
    private var played = 0
    private var dismissed = 0

    private fun open() {
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme {
                // Focusable, as the player around the card is.
                Box(Modifier.fillMaxSize().focusable()) {
                    TvUpNext(Samples.thePass, left, total = 15, fraction = .97f, onPlay = { played++ }, onWatchCredits = { dismissed++ })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())

    @Test
    fun countsDownToTheNextEpisode() {
        open()
        compose.onNodeWithText("Up next in 15 s").assertIsDisplayed()
        compose.runOnIdle { left = 14 }
        compose.onNodeWithText("Up next in 14 s").assertIsDisplayed()
        // The remote stays where it was as the seconds go.
        button("Play now").assertIsFocused()
    }

    @Test
    fun waitsToBeAskedWithoutACountdown() {
        left = null
        open()
        compose.onNodeWithText("Up next").assertIsDisplayed()
        button("Play now").assertIsFocused()
    }

    @Test
    fun remoteGoesBetweenTheTwoButtonsOnly() {
        open()
        for (key in listOf(Key.DirectionLeft, Key.DirectionUp, Key.DirectionDown)) press(key)
        button("Play now").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, played)
        press(Key.DirectionRight)
        button("Watch credits").assertIsFocused()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals(1, dismissed)
        assertEquals(1, played)
    }
}
