package io.github.arkmind.seedy.mobile.offline

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.scheduler.Requirements
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.format.year
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineLibrary
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.mobile.browse.BottomSheet
import io.github.arkmind.seedy.mobile.parts.HeaderButton
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.mobile.browse.topInset
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.player.offline.SmartDownload
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.ReleaseIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto

/** One title on the Downloads page: a movie or a show's saved episodes (with what they take together). */
private class Saved(val item: BaseItemDto, val entries: List<OfflineEntry>) {
    val size: Long get() = entries.sumOf { it.size }
    val smart: Boolean get() = entries.any { it.smart }
}

/**
 * Board "Android · Downloads": the phone's room and what Seedy takes of it, Smart Download, what's downloading
 * (Pause all, pause one, take one out of the queue) and what's on the phone; a title opens its page, a long press
 * offers to remove it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(session: UserSession, onBack: (() -> Unit)?, onSettings: () -> Unit, onOpen: (BaseItemDto) -> Unit, bottomPadding: Dp, title: String = t("Downloads")) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val key = remember(session) { OfflineSync.keyOf(session) }
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val progress by core.offline.progress.collectAsStateWithLifecycle()
    val device by core.device.flow.collectAsStateWithLifecycle()
    val engine = remember { OfflineEngine.get(context) }
    val live by engine.live.collectAsStateWithLifecycle()
    val waiting by engine.waiting.collectAsStateWithLifecycle()
    val entries = all[key].orEmpty()
    val view = remember(entries) { OfflineLibrary.view(entries) }
    val local = OfflineLibrary.Local(progress[key].orEmpty())
    var storage by remember { mutableStateOf<OfflineEngine.Storage?>(null) }
    LaunchedEffect(entries.size, entries.count { it.done }) { storage = engine.storage() }
    var removing by remember { mutableStateOf<Saved?>(null) }
    val saved = remember(view) {
        (view.shows.map { Saved(it.series, it.episodes) } + view.movies.map { Saved(it.item, listOf(it)) })
            .sortedByDescending { s -> s.entries.maxOf { it.doneAt } }
    }

    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = bottomPadding + 24.dp)) {
            item(key = "head") {
                Row(Modifier.fillMaxWidth().padding(top = topInset()).padding(end = 0.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onBack != null) HeaderButton(WebIcons.ArrowLeft, onBack, stroke = 2.2f) else Spacer(Modifier.width(6.dp))
                    SText(title, Modifier.weight(1f).padding(start = 6.dp), size = 22.sp, weight = 900, color = SeedyColors.White, maxLines = 1)
                    HeaderButton(OfflineIcons.Gear, onSettings, stroke = 2f)
                }
            }
            item(key = "room") { storage?.let { Room(it, Modifier.padding(top = 8.dp)) } }
            item(key = "smart") {
                val smartBytes = entries.filter { it.smart }.sumOf { it.size }
                val picked = entries.count { it.smart }
                Row(
                    Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SeedyColors.Panel).tap(onClick = onSettings)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF242424)), contentAlignment = Alignment.Center) {
                        SIcon(ReleaseIcons.Sparkles, size = 18.dp, color = LocalAccent.current, stroke = 2f)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        SText(if (device.smartDownload) t("Smart Download is on") else t("Smart Download is off"), size = 14.sp, weight = 700, color = SeedyColors.White)
                        SText(
                            if (device.smartDownload) {
                                t("Picked {n} of these for you · {used} of {space}", "n" to picked, "used" to OfflineText.size(smartBytes), "space" to OfflineText.size(device.smartSpaceGb * 1_000_000_000L))
                            } else t("Seedy can keep your next episodes here for you"),
                            size = 12.sp, color = SeedyColors.Text3, maxLines = 2,
                        )
                    }
                    SIcon(WebIcons.ChevronRight, size = 16.dp, color = Color(0xFF6A6A6A), stroke = 2.4f)
                }
            }
            if (view.coming.isNotEmpty() || view.failed.isNotEmpty()) {
                item(key = "coming-head") {
                    val paused = view.coming.isNotEmpty() && view.coming.all { it.state == OfflineState.Paused }
                    Heading(t("Downloading"), (view.coming.size + view.failed.size).toString()) {
                        if (view.coming.isNotEmpty()) {
                            SText(
                                if (paused) t("Resume all") else t("Pause all"),
                                Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).tap { if (paused) engine.resumeAll() else engine.pauseAll() }.padding(horizontal = 6.dp, vertical = 7.dp),
                                size = 13.sp, weight = 700, color = SeedyColors.TextHero,
                            )
                        }
                    }
                }
                items(view.coming, key = { "c" + it.itemId }) { e ->
                    val p = live[e.downloadId]
                    val total = p?.total?.takeIf { it > 0 } ?: e.size
                    val line = when (e.state) {
                        OfflineState.Downloading -> listOfNotNull(
                            p?.let { t("{done} of {total}", "done" to OfflineText.size(it.bytes), "total" to OfflineText.size(total)) } ?: OfflineText.size(total),
                            if (e.smart) t("Smart Download") else null,
                        ).joinToString(" · ")
                        OfflineState.Paused -> t("Paused · {size}", "size" to OfflineText.size(total))
                        else -> when {
                            waiting and Requirements.NETWORK_UNMETERED != 0 -> t("Waiting for Wi-Fi · {size}", "size" to OfflineText.size(total))
                            waiting and Requirements.DEVICE_CHARGING != 0 -> t("Waiting for a charger · {size}", "size" to OfflineText.size(total))
                            waiting and Requirements.NETWORK != 0 -> t("Waiting for a connection · {size}", "size" to OfflineText.size(total))
                            else -> t("Next in line · {size}", "size" to OfflineText.size(total))
                        }
                    }
                    QueueRow(
                        e, line, if (e.state == OfflineState.Downloading) (p?.percent ?: 0f) / 100f else null,
                        icon = when (e.state) {
                            OfflineState.Downloading -> WebIcons.Pause
                            OfflineState.Paused -> WebIcons.Play
                            else -> WebIcons.Close
                        },
                        label = when (e.state) {
                            OfflineState.Downloading -> t("Pause {title}", "title" to OfflineText.name(e.item))
                            OfflineState.Paused -> t("Resume {title}", "title" to OfflineText.name(e.item))
                            else -> t("Remove {title} from the queue", "title" to OfflineText.name(e.item))
                        },
                    ) {
                        when (e.state) {
                            OfflineState.Downloading -> engine.pause(e.downloadId)
                            OfflineState.Paused -> engine.resume(e.downloadId)
                            else -> scope.launch { OfflineDownloads.remove(context, key, setOf(e.itemId)) }
                        }
                    }
                }
                items(view.failed, key = { "f" + it.itemId }) { e ->
                    QueueRow(e, t("Couldn't download · tap to try again"), null, WebIcons.Close, t("Remove {title}", "title" to OfflineText.name(e.item)), onRow = {
                        if (!session.offline) scope.launch { OfflineDownloads.retry(context, session, e) }
                    }) { scope.launch { OfflineDownloads.remove(context, key, setOf(e.itemId)) } }
                }
            }
            if (saved.isNotEmpty()) {
                item(key = "saved-head") { Heading(t("On this phone"), tn(saved.size, "{n} title", "{n} titles")) }
                items(saved, key = { "s" + it.item.id }) { s ->
                    val line = savedLine(s, local, core.offline, key, device)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(12.dp))
                            .combinedClickable(onClick = { onOpen(s.item) }, onLongClick = { removing = s })
                            .padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Thumb(s.item)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SText(s.item.name.orEmpty(), Modifier.weight(1f, fill = false), size = 14.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
                                if (s.smart) SmartChip()
                            }
                            SText(line, size = 12.sp, color = SeedyColors.Text3, maxLines = 1)
                        }
                        SText(OfflineText.size(s.size), size = 12.sp, weight = 700, color = SeedyColors.TextHero)
                        SIcon(WebIcons.ChevronRight, size = 16.dp, color = Color(0xFF6A6A6A), stroke = 2.4f)
                    }
                }
            }
            if (view.empty) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SIcon(WebIcons.Download, size = 32.dp, color = SeedyColors.Text3)
                        SText(t("Nothing on this phone yet"), size = 16.sp, weight = 800, color = SeedyColors.White)
                        SText(
                            t("Tap Download on a movie or a show to watch it without a connection."),
                            size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Text2, align = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }
        removing?.let { s ->
            BottomSheet(onDismiss = { removing = null }) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SText(t("Remove {title} from this phone?", "title" to s.item.name.orEmpty()), size = 17.sp, weight = 800, color = SeedyColors.White)
                    SText(
                        if (s.entries.size > 1) tn(s.entries.size, "{n} episode · {size}", "{n} episodes · {size}", "size" to OfflineText.size(s.size))
                        else t("Frees {size}. You can download it again later.", "size" to OfflineText.size(s.size)),
                        size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Text2,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF262626)).tap { removing = null }, contentAlignment = Alignment.Center) {
                            SText(t("Cancel"), size = 14.sp, weight = 700, color = SeedyColors.White)
                        }
                        Box(
                            Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(SeedyColors.Inverse).tap {
                                removing = null
                                scope.launch { OfflineDownloads.remove(context, key, s.entries.map { it.itemId }.toSet()) }
                            },
                            contentAlignment = Alignment.Center,
                        ) { SText(t("Remove"), size = 14.sp, weight = 800, color = SeedyColors.InkInverse) }
                    }
                }
            }
        }
    }
}

/** "Show · 2 episodes · High", "Movie · 48 min left", "Movie · from your watchlist", "Movie · watched · goes in 3 days". */
private fun savedLine(
    s: Saved,
    local: OfflineLibrary.Local,
    index: io.github.arkmind.seedy.core.offline.OfflineIndex,
    key: io.github.arkmind.seedy.core.offline.OfflineIndex.Key,
    device: io.github.arkmind.seedy.core.data.DeviceSettings,
): String {
    val quality = s.entries.map { it.quality }.distinct().singleOrNull()?.let { OfflineText.quality(it) }
    if (s.entries.first().isEpisode) {
        val new = s.entries.all { it.reason == "new" }
        return listOfNotNull(
            t("Show"),
            if (new) tn(s.entries.size, "{n} new episode", "{n} new episodes") else tn(s.entries.size, "{n} episode", "{n} episodes"),
            quality,
        ).joinToString(" · ")
    }
    val e = s.entries.first()
    val item = local.apply(e.item)
    val goes = SmartDownload.goesAt(index, key, e, device)
    val detail = when {
        goes != null -> t("watched") + " · " + OfflineText.goesIn(goes)
        SmartDownload.watchedAt(index, key, e) != null -> t("watched")
        (item.userData?.playbackPositionTicks ?: 0) > 0 -> timeLeft(item.remainingSeconds)
        e.reason == "watchlist" -> t("from your watchlist")
        e.reason == "picks" -> t("picked for you")
        else -> item.year?.toString()
    }
    return listOfNotNull(t("Movie"), detail).joinToString(" · ")
}

@Composable
private fun Heading(title: String, count: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SText(title, size = 15.sp, weight = 800, color = SeedyColors.White)
        SText(count, Modifier.weight(1f), size = 13.sp, weight = 700, color = SeedyColors.Text3)
        trailing()
    }
}

@Composable
private fun Thumb(item: BaseItemDto) {
    val viewer = LocalViewer.current
    Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(9.dp)).background(SeedyColors.Surface)) {
        Artwork(viewer.images?.landscape(item, 320, viewer.episodeImages), Modifier.fillMaxSize())
    }
}

/** A title on its way: its picture, name, progress bar while it downloads, the line under it and one button. */
@Composable
private fun QueueRow(e: OfflineEntry, line: String, fraction: Float?, icon: io.github.arkmind.seedy.ui.icons.IconDef, label: String, onRow: (() -> Unit)? = null, onButton: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(12.dp)).then(if (onRow != null) Modifier.tap(onClick = onRow) else Modifier)
            .padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Thumb(e.item)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SText(OfflineText.name(e.item), size = 14.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
            if (fraction != null) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(SeedyColors.Surface2)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(SeedyColors.White))
                }
            }
            SText(line, size = 12.sp, color = if (e.state == OfflineState.Failed) SeedyColors.Danger else SeedyColors.Text3, maxLines = 1)
        }
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).tap(onClick = onButton).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            SIcon(icon, size = if (icon == WebIcons.Close) 18.dp else 20.dp, color = if (icon == WebIcons.Close) SeedyColors.Text2 else SeedyColors.White, stroke = 2.4f)
        }
    }
}

/** The little "✦ Smart" tag: Smart Download picked it. */
@Composable
fun SmartChip() {
    Row(
        Modifier.height(18.dp).border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(6.dp)).padding(start = 4.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SIcon(ReleaseIcons.Sparkles, size = 10.dp, color = SeedyColors.TextHero, stroke = 2f)
        SText(t("Smart"), size = 10.sp, weight = 800, color = SeedyColors.TextHero, maxLines = 1)
    }
}

/** The storage card: "12.7 GB used by Seedy · 31 GB free", the bar and its key. */
@Composable
fun Room(s: OfflineEngine.Storage, modifier: Modifier = Modifier) {
    val total = s.total.coerceAtLeast(1).toFloat()
    val others = (s.total - s.free - s.seedy).coerceAtLeast(0)
    Column(
        modifier.padding(horizontal = 2.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(SeedyColors.Panel).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            SText(OfflineText.size(s.seedy), size = 20.sp, weight = 900, color = SeedyColors.White)
            SText(" " + t("used by Seedy"), Modifier.weight(1f).padding(bottom = 2.dp), size = 13.sp, color = SeedyColors.Text2)
            SText(t("{size} free", "size" to OfflineText.size(s.free)), Modifier.padding(bottom = 2.dp), size = 13.sp, weight = 700, color = SeedyColors.TextHero)
        }
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (s.seedy > 0) Box(Modifier.weight((s.seedy / total).coerceAtLeast(0.01f)).fillMaxHeight().background(SeedyColors.Inverse))
            if (others > 0) Box(Modifier.weight((others / total).coerceAtLeast(0.01f)).fillMaxHeight().background(Color(0xFF5A5A5A)))
            Box(Modifier.weight((s.free / total).coerceAtLeast(0.01f)).fillMaxHeight().background(SeedyColors.Surface2))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(t("Seedy"), SeedyColors.Inverse)
            Key(t("Other apps"), Color(0xFF5A5A5A))
            Key(t("Free"), SeedyColors.Surface2, ring = true)
        }
    }
}

@Composable
private fun Key(label: String, color: Color, ring: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color).then(if (ring) Modifier.border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(2.dp)) else Modifier))
        SText(label, size = 12.sp, color = SeedyColors.Text2)
    }
}
