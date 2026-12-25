package io.github.arkmind.seedy.core.settings

import io.github.arkmind.seedy.core.seedy.HomeRowPref
import io.github.arkmind.seedy.core.seedy.UserPrefs
import io.github.arkmind.seedy.core.settings.SettingsState.Companion.Keys
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowsTest {
    private fun nextUp(combine: Boolean): RowView {
        val prefs = UserPrefs(rows = listOf(HomeRowPref("nextup", enabled = false)), custom = mapOf(Keys.CombineNextUp to JsonPrimitive(combine)))
        return SettingsState(seedy = true, prefs = prefs).rows().first { it.kind == "nextup" }
    }

    @Test
    fun nextUpInContinueWatchingHasNoSwitchOfItsOwn() {
        assertTrue(nextUp(combine = true).mixedIn)
        assertEquals("Shown in Continue watching", nextUp(combine = true).help)
        // What the person had set is kept, for when the two rows are apart again.
        assertFalse(nextUp(combine = true).enabled)
        assertFalse(nextUp(combine = false).mixedIn)
    }
}
