package io.github.arkmind.seedy.tv.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.data.DeviceSettings
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.Connectivity
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.settings.Choice
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.SmartDownload
import io.github.arkmind.seedy.tv.settings.TvChoiceRow
import io.github.arkmind.seedy.tv.settings.TvInfoRow
import io.github.arkmind.seedy.tv.settings.TvSectionTitle
import io.github.arkmind.seedy.tv.settings.TvSwitchRow
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.currentSession
import kotlinx.coroutines.launch

private const val GB = 1_000_000_000L

/**
 * Settings · Downloads on the TV (the phone's page for the remote): quality, when downloads run, Smart Download and
 * what it may pick, room, going offline, and deleting everything (OK twice). [onManage] opens the Downloads page.
 */
@Composable
fun TvDownloadsSection(f: (String) -> FocusRequester?, onManage: () -> Unit) {
    val session = currentSession()
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val key = remember(session) { OfflineSync.keyOf(session) }
    val device by core.device.flow.collectAsStateWithLifecycle()
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val entries = all[key].orEmpty()
    val done = entries.filter { it.done }
    var lastSync by remember { mutableLongStateOf(0L) }
    var syncing by remember { mutableStateOf(false) }
    var deleting by remember { mutableIntStateOf(0) }
    LaunchedEffect(key) { lastSync = core.offline.profile(key)?.lastSync ?: 0L }

    fun set(change: (DeviceSettings) -> DeviceSettings) {
        core.device.update(change)
        SmartDownload.schedule(context)
        SmartDownload.soon(context)
    }
    fun tidy() {
        scope.launch { SmartDownload.tidy(context, core, key) }
    }
    val on = device.smartDownload
    val smartBytes = entries.filter { it.smart }.sumOf { it.size }

    TvSectionTitle(t("On this TV"))
    TvInfoRow(
        t("Manage downloads"), t("Pause, remove or open what's saved"),
        tn(done.size, "{n} title", "{n} titles") + " · " + OfflineText.size(done.sumOf { it.size }), onClick = onManage, chevron = true, focus = f("manage"),
    )
    TvSectionTitle(t("Quality"))
    TvChoiceRow(
        t("Download quality"), t("High is about 1.4 GB an hour. Original keeps 4K and HDR."),
        listOf(Choice("saver", t("Data saver")), Choice("high", t("High")), Choice("original", t("Original"))),
        device.downloadQuality, { v -> set { it.copy(downloadQuality = v) } }, device = true, focus = f("quality"),
    )
    TvSwitchRow(t("Ask each time"), t("Pick the quality and the episodes before every download"), device.downloadAsk, { v -> set { it.copy(downloadAsk = v) } })
    TvSectionTitle(t("When"))
    TvSwitchRow(t("Only on Wi-Fi"), t("A wired connection counts too. Downloads wait and pick up where they stopped."), device.downloadWifiOnly, { v -> set { it.copy(downloadWifiOnly = v) } }, device = true)
    TvSectionTitle(t("Smart Download"))
    TvSwitchRow(
        t("Smart Download"),
        t("Seedy keeps what you're likely to watch next on this TV, downloading it in the background.") +
            if (on) " " + tn(entries.count { it.smart }, "Now: {n} title, {used} of {space}.", "Now: {n} titles, {used} of {space}.", "used" to OfflineText.size(smartBytes), "space" to OfflineText.size(device.smartSpaceGb * GB)) else "",
        on, { v -> set { it.copy(smartDownload = v) } }, device = true, focus = f("smart"),
    )
    if (on) {
        TvChoiceRow(
            t("Next episodes"), t("Of the shows you're watching"),
            listOf(Choice(0, t("Off")), Choice(1, t("1 ahead")), Choice(2, t("2 ahead")), Choice(3, t("3 ahead"))),
            if (device.smartNext) device.smartAhead else 0, { v -> set { it.copy(smartNext = v > 0, smartAhead = if (v > 0) v else it.smartAhead) } },
        )
        TvChoiceRow(
            t("Your watchlist"), t("From the top of the list"),
            listOf(Choice(0, t("Off")), Choice(2, t("2 titles")), Choice(4, t("4 titles")), Choice(8, t("8 titles"))),
            if (device.smartWatchlist) device.smartWatchlistCount else 0, { v -> set { it.copy(smartWatchlist = v > 0, smartWatchlistCount = if (v > 0) v else it.smartWatchlistCount) } },
        )
        TvSwitchRow(t("New episodes"), t("Of shows you follow, the night they arrive"), device.smartNew, { v -> set { it.copy(smartNew = v) } })
        TvChoiceRow(
            t("Picks for you"), t("A few titles like the ones you finish"),
            listOf(Choice(0, t("Off")), Choice(2, t("2 titles")), Choice(4, t("4 titles")), Choice(6, t("6 titles"))),
            if (device.smartPicks) device.smartPicksCount else 0, { v -> set { it.copy(smartPicks = v > 0, smartPicksCount = if (v > 0) v else it.smartPicksCount) } },
        )
        TvChoiceRow(
            t("Space it can use"), t("Your own downloads don't count"),
            (listOf(5, 10, 15, 25, 50, 100) + device.smartSpaceGb).distinct().sorted().map { Choice(it, OfflineText.size(it * GB)) },
            device.smartSpaceGb, { v -> set { it.copy(smartSpaceGb = v) } }, device = true,
        )
    }
    TvChoiceRow(
        t("Remove what I've watched"), t("Favorites are never removed"),
        listOf(0, 1, 7, 30, -1).map { Choice(it, OfflineText.removeAfter(it)) },
        device.removeWatchedDays, { v -> set { it.copy(removeWatchedDays = v) }; tidy() },
    )
    TvSectionTitle(t("Storage"))
    TvChoiceRow(
        t("Use up to"), t("When full, the oldest watched downloads go first"),
        (listOf(0, 10, 20, 50, 100, 200) + device.downloadLimitGb).distinct().sorted().map { Choice(it, if (it <= 0) t("No limit") else OfflineText.size(it * GB)) },
        device.downloadLimitGb, { v -> set { it.copy(downloadLimitGb = v) }; tidy() }, device = true,
    )
    TvSectionTitle(t("Offline"))
    TvSwitchRow(t("Go offline on its own"), t("Without a connection, Seedy opens what's on this TV"), device.offlineAuto, { v -> set { it.copy(offlineAuto = v) } }, device = true)
    TvInfoRow(
        t("Sync what I watched offline"), t("Watched marks, places and watchlist changes go to the server when it's back"),
        if (syncing) t("Syncing…") else OfflineText.synced(lastSync),
        onClick = {
            if (!syncing && !session.offline && Connectivity.online(context)) {
                syncing = true
                scope.launch {
                    runCatching { OfflineSync.run(session, core.offline) }
                    lastSync = core.offline.profile(key)?.lastSync ?: lastSync
                    syncing = false
                }
            }
        },
    )
    if (entries.isNotEmpty()) {
        TvInfoRow(
            t("Delete all downloads"),
            if (deleting > 0) t("Press OK again to delete them") else t("Everything Seedy saved on this TV, for every profile"),
            OfflineText.size(entries.sumOf { it.size }),
            onClick = {
                if (deleting == 0) deleting = 1
                else {
                    deleting = 0
                    scope.launch { OfflineDownloads.removeAll(context) }
                }
            },
        )
    }
}
