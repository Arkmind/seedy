package io.github.arkmind.seedy.mobile.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.data.DeviceSettings
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.settings.Choice
import io.github.arkmind.seedy.mobile.browse.BottomSheet
import io.github.arkmind.seedy.mobile.offline.Tick
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.player.offline.SmartDownload
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.launch

/**
 * Board "Android · Settings · Downloads": quality and Ask each time, when downloads run, Smart Download and what it may
 * pick, where they're saved and the most they may take, going offline on its own and the last sync, Delete all.
 * Everything here stays on this phone.
 */
@Composable
fun DownloadsPage(session: UserSession, onBack: () -> Unit, onManage: () -> Unit) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val device by core.device.flow.collectAsStateWithLifecycle()
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val key = remember(session) { OfflineSync.keyOf(session) }
    val entries = all[key].orEmpty()
    val everything = all.values.flatten()
    val sheet = rememberSheet()
    var storage by remember { mutableStateOf<OfflineEngine.Storage?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var lastSync by remember { mutableStateOf(0L) }
    var syncing by remember { mutableStateOf(false) }
    LaunchedEffect(everything.size) {
        storage = OfflineEngine.get(context).storage()
        lastSync = core.offline.profile(key)?.lastSync ?: 0L
    }
    val gb = 1_000_000_000L
    fun set(change: (DeviceSettings) -> DeviceSettings) {
        core.device.update(change)
        // When (Wi-Fi, charger) and Smart Download's choices take effect on the next background pass.
        SmartDownload.schedule(context)
        SmartDownload.soon(context)
    }
    val smartBytes = entries.filter { it.smart }.sumOf { it.size }
    val card = OfflineEngine.memoryCard(context)

    SettingsPage(t("Downloads"), t("What Seedy keeps on this phone for when there's no connection, and how much room it takes."), onBack, overlay = { SheetHost(sheet) }) {
        Section(t("Quality")) {
            row {
                SegRow(
                    t("Download quality"), t("High is about 1.4 GB an hour. Original keeps 4K and HDR, for a tablet on a TV."),
                    listOf(Choice("saver", t("Data saver")), Choice("high", t("High")), Choice("original", t("Original"))),
                    device.downloadQuality, device = true,
                ) { v -> set { it.copy(downloadQuality = v) } }
            }
            row { SwitchRow(t("Ask each time"), t("Pick the quality and the episodes before every download"), device.downloadAsk) { v -> set { it.copy(downloadAsk = v) } } }
        }
        Section(t("When")) {
            row { SwitchRow(t("Only on Wi-Fi"), t("Downloads wait for Wi-Fi and pick up where they stopped"), device.downloadWifiOnly, device = true) { v -> set { it.copy(downloadWifiOnly = v) } } }
            row { SwitchRow(t("Only while charging"), t("Good for big seasons overnight"), device.downloadCharging, device = true) { v -> set { it.copy(downloadCharging = v) } } }
        }
        Section(t("Smart Download"), foot = smartFoot(device)) {
            row {
                SwitchRow(
                    t("Smart Download"),
                    t("Seedy keeps what you're likely to watch next on this phone, downloading it in the background.") +
                        if (device.smartDownload) " " + tn(entries.count { it.smart }, "Now: {n} title, {used} of {space}.", "Now: {n} titles, {used} of {space}.", "used" to OfflineText.size(smartBytes), "space" to OfflineText.size(device.smartSpaceGb * gb)) else "",
                    device.smartDownload, device = true,
                ) { v -> set { it.copy(smartDownload = v) } }
            }
            row {
                Box(Modifier.alpha(if (device.smartDownload) 1f else 0.4f)) {
                    StackRow(t("What it can download"), t("Tick what Seedy may pick from. It starts with what you're most likely to play.")) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Rule(t("Next episodes"), t("Of the shows you're watching"), device.smartNext, device.smartDownload, { v -> set { it.copy(smartNext = v) } }, listOf(1 to t("1 ahead"), 2 to t("2 ahead"), 3 to t("3 ahead")), device.smartAhead) { v -> set { it.copy(smartAhead = v) } }
                            Rule(t("Your watchlist"), t("From the top of the list"), device.smartWatchlist, device.smartDownload, { v -> set { it.copy(smartWatchlist = v) } }, listOf(2 to t("2 titles"), 4 to t("4 titles"), 8 to t("8 titles")), device.smartWatchlistCount) { v -> set { it.copy(smartWatchlistCount = v) } }
                            Rule(t("New episodes"), t("Of shows you follow, the night they arrive"), device.smartNew, device.smartDownload, { v -> set { it.copy(smartNew = v) } })
                            Rule(t("Picks for you"), t("A few titles like the ones you finish"), device.smartPicks, device.smartDownload, { v -> set { it.copy(smartPicks = v) } }, listOf(2 to t("2 titles"), 4 to t("4 titles"), 6 to t("6 titles")), device.smartPicksCount) { v -> set { it.copy(smartPicksCount = v) } }
                        }
                    }
                }
            }
            row {
                PickRow(t("Space it can use"), t("Your own downloads don't count"), OfflineText.size(device.smartSpaceGb * gb), device = true) {
                    sheet.open(t("Space it can use"), choices(withValue(listOf(5, 10, 15, 25, 50, 100), device.smartSpaceGb)) { OfflineText.size(it * gb) }, device.smartSpaceGb) { v -> set { it.copy(smartSpaceGb = v) } }
                }
            }
            row {
                PickRow(t("Remove what I've watched"), t("Favorites are never removed"), OfflineText.removeAfter(device.removeWatchedDays)) {
                    sheet.open(t("Remove what I've watched"), choices(listOf(0, 1, 7, 30, -1)) { OfflineText.removeAfter(it) }, device.removeWatchedDays) { v ->
                        set { it.copy(removeWatchedDays = v) }
                        scope.launch { SmartDownload.tidy(context, core, key) }
                    }
                }
            }
        }
        Section(t("Storage")) {
            row {
                val on = OfflineEngine.peek()?.volume ?: device.downloadVolume
                PickRow(
                    t("Save downloads to"),
                    storage?.let { t("{size} free", "size" to OfflineText.size(it.free)) },
                    if (on == 1) t("Memory card") else t("Phone"), device = true,
                ) {
                    when {
                        card == null -> sheet.open(t("Save downloads to"), listOf(Choice(0, t("Phone"))), 0) {}
                        everything.isNotEmpty() -> sheet.open(
                            t("Delete your downloads to switch"), listOf(Choice(on, if (on == 1) t("Memory card") else t("Phone"))), on,
                        ) {}
                        else -> sheet.open(t("Save downloads to"), listOf(Choice(0, t("Phone")), Choice(1, t("Memory card"))), on) { v ->
                            core.device.update { it.copy(downloadVolume = v) }
                            OfflineEngine.restart(context)
                            scope.launch { storage = OfflineEngine.get(context).storage() }
                        }
                    }
                }
            }
            row {
                PickRow(
                    t("Use up to"), t("When full, the oldest watched downloads go first"),
                    if (device.downloadLimitGb <= 0) t("No limit") else OfflineText.size(device.downloadLimitGb * gb), device = true,
                ) {
                    sheet.open(t("Use up to"), choices(withValue(listOf(0, 10, 20, 50, 100, 200), device.downloadLimitGb)) { if (it <= 0) t("No limit") else OfflineText.size(it * gb) }, device.downloadLimitGb) { v ->
                        set { it.copy(downloadLimitGb = v) }
                        scope.launch { SmartDownload.tidy(context, core, key) }
                    }
                }
            }
            row {
                val done = entries.filter { it.done }
                PickRow(t("Manage downloads"), tn(done.size, "{n} title", "{n} titles") + " · " + OfflineText.size(done.sumOf { it.size }), "", onClick = onManage)
            }
        }
        Section(t("Offline")) {
            row {
                SwitchRow(t("Go offline on its own"), t("With no connection, Seedy opens what's on this phone instead of an error"), device.offlineAuto, device = true) { v ->
                    core.device.update { it.copy(offlineAuto = v) }
                }
            }
            row {
                PickRow(
                    t("Sync"), t("Watched marks, progress, watchlist and favorites send when you're back online"),
                    if (syncing) t("Syncing…") else OfflineText.synced(lastSync),
                ) {
                    if (session.offline || syncing) return@PickRow
                    syncing = true
                    scope.launch {
                        runCatching { OfflineSync.run(session, core.offline) }
                        lastSync = core.offline.profile(key)?.lastSync ?: lastSync
                        syncing = false
                    }
                }
            }
        }
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp)) {
            Row(
                Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(SeedyColors.Panel)
                    .tap(enabled = everything.isNotEmpty()) { confirmDelete = true }.alpha(if (everything.isNotEmpty()) 1f else 0.5f),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
            ) {
                SIcon(WebIcons.Trash, size = 18.dp, color = SeedyColors.Danger, stroke = 2.2f)
                SText(t("Delete all downloads"), size = 14.sp, weight = 800, color = SeedyColors.Danger)
            }
        }
        SaveLine()
    }
    if (confirmDelete) {
        BottomSheet(onDismiss = { confirmDelete = false }) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SText(t("Delete all downloads?"), size = 17.sp, weight = 800, color = SeedyColors.White)
                SText(
                    t("Every title saved on this phone goes, for every profile. What you watched offline is already kept for the next sync."),
                    size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Text2,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF262626)).tap { confirmDelete = false }, contentAlignment = Alignment.Center) {
                        SText(t("Cancel"), size = 14.sp, weight = 700, color = SeedyColors.White)
                    }
                    Box(
                        Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(SeedyColors.Danger).tap {
                            confirmDelete = false
                            scope.launch {
                                OfflineDownloads.removeAll(context)
                                storage = OfflineEngine.get(context).storage()
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) { SText(t("Delete all"), size = 14.sp, weight = 800, color = SeedyColors.InkInverse) }
                }
            }
        }
    }
}

/** What Smart Download waits for, as the When settings say. */
private fun smartFoot(s: DeviceSettings): String = when {
    s.downloadWifiOnly && s.downloadCharging -> t("Runs on Wi-Fi and while charging, so it never touches your data or battery.")
    s.downloadWifiOnly -> t("Runs on Wi-Fi, so it never touches your mobile data.")
    s.downloadCharging -> t("Runs while charging, on Wi-Fi or mobile data.")
    else -> t("Runs whenever there's a connection, Wi-Fi or mobile data.")
}

/** One thing Smart Download may pick from: a tick box with its name, and how many when it's a list. */
@Composable
private fun Rule(name: String, help: String, on: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit, options: List<Pair<Int, String>> = emptyList(), value: Int = 0, onValue: (Int) -> Unit = {}) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SeedyColors.Row).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().tap(role = Role.Checkbox, enabled = enabled) { onToggle(!on) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tick(on)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                SText(name, size = 13.sp, weight = 700, color = if (on) SeedyColors.White else SeedyColors.TextHero)
                SText(help, size = 11.sp, lineHeight = 1.35f, color = SeedyColors.Text3)
            }
        }
        if (options.isNotEmpty()) {
            Segmented(
                options.map { Choice(it.first, it.second) }, value, { if (enabled && on) onValue(it) },
                Modifier.alpha(if (on) 1f else 0.4f), height = 34.dp, well = Color(0xFF242424), wellRadius = 12.dp, radius = 9.dp,
            )
        }
    }
}
