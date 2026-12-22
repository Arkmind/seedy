package io.github.arkmind.seedy.core.home

import io.github.arkmind.seedy.core.seedy.HomeRowPref
import io.github.arkmind.seedy.core.seedy.PrivacyPrefs
import io.github.arkmind.seedy.core.seedy.UserPrefs
import io.github.arkmind.seedy.core.settings.SettingsState.Companion.Keys
import kotlinx.serialization.json.JsonElement
import org.jellyfin.sdk.model.api.UserConfiguration
import java.util.UUID

/** The person's settings that decide Home's rows and their titles: when one changes, Home loads again. */
data class HomeSettings(
    val rowOrder: String? = null,
    val rows: List<HomeRowPref> = emptyList(),
    val hiddenRows: List<String> = emptyList(),
    val hiddenSeeds: List<String> = emptyList(),
    val privacy: PrivacyPrefs? = null,
    /** Next up: in Continue watching or not, how long a show stays, shows being watched again. */
    val nextUp: List<JsonElement?> = emptyList(),
    val libraryOrder: List<UUID> = emptyList(),
    val hiddenMedia: List<UUID> = emptyList(),
    val hiddenLatest: List<UUID> = emptyList(),
    val hidePlayedInLatest: Boolean? = null,
) {
    /** With Seedy's part from [prefs]. */
    fun with(prefs: UserPrefs?) = copy(
        rowOrder = prefs?.rowOrder,
        rows = prefs?.rows.orEmpty(),
        hiddenRows = prefs?.hiddenRows.orEmpty(),
        hiddenSeeds = prefs?.hiddenSeeds.orEmpty(),
        privacy = prefs?.privacy,
        nextUp = listOf(Keys.CombineNextUp, Keys.NextUpDays, Keys.Rewatching).map { prefs?.custom?.get(it) },
    )

    /** With Jellyfin's part from [config]. */
    fun with(config: UserConfiguration?) = copy(
        libraryOrder = config?.orderedViews.orEmpty(),
        hiddenMedia = config?.myMediaExcludes.orEmpty(),
        hiddenLatest = config?.latestItemsExcludes.orEmpty(),
        hidePlayedInLatest = config?.hidePlayedInLatest,
    )
}
