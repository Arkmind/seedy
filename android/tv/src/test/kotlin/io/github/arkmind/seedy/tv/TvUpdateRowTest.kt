package io.github.arkmind.seedy.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import io.github.arkmind.seedy.tv.settings.TvInfoRow
import io.github.arkmind.seedy.tv.settings.TvUpdateRow
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.update.UpdateCheck
import io.github.arkmind.seedy.ui.update.UpdateRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings › About Seedy › Check for updates. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi", sdk = [35])
class TvUpdateRowTest {
    @get:Rule val compose = createComposeRule()

    private var check by mutableStateOf(UpdateCheck.Idle)
    private var offering by mutableStateOf(false)
    private var presses = 0

    private fun open() {
        compose.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            SeedyTheme {
                Column {
                    TvInfoRow("Other", null, "")
                    TvUpdateRow(UpdateRow(check, offering) { presses++ })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun row(text: String) = compose.onNode(hasText(text) and hasClickAction())

    @Test
    fun pressingItChecksAndSaysWhatItFound() {
        open()
        row("Check for updates").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, presses)
        for ((state, text) in listOf(UpdateCheck.Checking to "Checking…", UpdateCheck.UpToDate to "Up to date", UpdateCheck.Failed to "Couldn’t check")) {
            check = state
            compose.waitForIdle()
            row(text).assertExists()
        }
    }

    @Test
    fun getsTheRemoteBackFromTheUpdateScreen() {
        open()
        offering = true
        compose.waitForIdle()
        row("Other").performSemanticsAction(SemanticsActions.RequestFocus)
        row("Other").assertIsFocused()
        offering = false
        compose.waitForIdle()
        row("Check for updates").assertIsFocused()
    }
}
