package io.github.arkmind.seedy.core.home

import io.github.arkmind.seedy.core.seedy.HomeRowPref
import io.github.arkmind.seedy.core.seedy.UserPrefs
import io.github.arkmind.seedy.core.settings.SettingsState.Companion.Keys
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HomeSettingsTest {
    private val before = HomeSettings().with(UserPrefs())

    private fun custom(key: String, value: JsonPrimitive) = before.with(UserPrefs(custom = mapOf(key to value)))

    @Test
    fun nextUpSettingsChangeHome() {
        assertNotEquals(before, custom(Keys.CombineNextUp, JsonPrimitive(true)))
        assertNotEquals(before, custom(Keys.NextUpDays, JsonPrimitive(30)))
        assertNotEquals(before, custom(Keys.Rewatching, JsonPrimitive(true)))
    }

    @Test
    fun rowsChangeHome() {
        assertNotEquals(before, before.with(UserPrefs(rowOrder = "mine", rows = listOf(HomeRowPref("nextup", enabled = false)))))
    }

    @Test
    fun otherSettingsLeaveHomeAlone() {
        assertEquals(before, custom(Keys.Accent, JsonPrimitive("#ff0000")))
        assertEquals(before, before.with(UserPrefs(notifyRequests = false)))
    }
}
