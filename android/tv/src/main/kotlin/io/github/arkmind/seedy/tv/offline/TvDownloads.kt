package io.github.arkmind.seedy.tv.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineLibrary
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.tv.parts.TvButton
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusScale
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto

/**
 * The TV's Downloads (the phone's board for the remote): the room on this TV and Smart Download, what's coming (OK
 * pauses or resumes it), what didn't download (OK tries again), then what's on this TV, a show to a row (OK opens it).
 * Each row's trash removes it, after asking.
 */
@Composable
fun TvDownloadsPlace(session: UserSession, onOpen: (BaseItemDto) -> Unit, onSettings: () -> Unit, start: Dp = RailInset) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val key = remember(session) { OfflineSync.keyOf(session) }
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val device by core.device.flow.collectAsStateWithLifecycle()
    val engine = remember { OfflineEngine.get(context) }
    val live by engine.live.collectAsStateWithLifecycle()
    val waiting by engine.waiting.collectAsStateWithLifecycle()
    val entries = all[key].orEmpty()
    val view = remember(entries) { OfflineLibrary.view(entries) }
    val used = entries.filter { it.done }.sumOf { it.size }
    val storage by produceState<OfflineEngine.Storage?>(null, used) { value = engine.storage() }
    var removing by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        // The list itself starts past the rail, so Right from the rail finds it.
        LazyColumn(Modifier.fillMaxSize().padding(start = start), contentPadding = PaddingValues(end = 96.bp, top = 64.bp, bottom = 120.bp), verticalArrangement = Arrangement.spacedBy(10.bp)) {
            item(key = "head") {
                Row(Modifier.fillMaxWidth().padding(bottom = 12.bp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.bp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.bp)) {
                        SText(t("Downloads"), size = 44.bsp, weight = 900, color = SeedyColors.White)
                        val room = storage?.let { s -> t("{used} on this TV · {free} free", "used" to OfflineText.size(s.seedy), "free" to OfflineText.size(s.free)) }
                        val smart = if (device.smartDownload) t("Smart Download on") else t("Smart Download off")
                        SText(listOfNotNull(room, smart).joinToString(" · "), size = 20.bsp, color = SeedyColors.Text2)
                    }
                    TvButton(t("Download settings"), onSettings, icon = OfflineIcons.Gear, modifier = if (view.empty) Modifier.focusRequester(first) else Modifier)
                }
            }
            if (view.empty) {
                item(key = "empty") {
                    Column(Modifier.padding(top = 80.bp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.bp)) {
                        SIcon(WebIcons.Download, size = 64.bp, color = SeedyColors.Text3, stroke = 2f)
                        SText(t("Nothing downloaded yet"), size = 30.bsp, weight = 800, color = SeedyColors.White)
                        SText(t("Choose Download on a movie or a show to watch it without a connection."), size = 21.bsp, color = SeedyColors.Text2)
                    }
                }
            }
            if (view.coming.isNotEmpty()) {
                item(key = "coming") {
                    Row(Modifier.padding(top = 18.bp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Title(t("Downloading"), Modifier.weight(1f))
                        val paused = view.coming.all { it.state == OfflineState.Paused }
                        TvButton(if (paused) t("Resume all") else t("Pause all"), { if (paused) engine.resumeAll() else engine.pauseAll() })
                    }
                }
                items(view.coming, key = { "c" + it.itemId }) { e ->
                    val p = live[e.downloadId]
                    val line = when {
                        e.state == OfflineState.Paused -> t("Paused")
                        e.state == OfflineState.Queued && waiting > 0 && device.downloadWifiOnly -> t("Waiting for Wi-Fi")
                        e.state == OfflineState.Queued -> t("Waiting to download")
                        p != null -> t("{done} of {size}", "done" to OfflineText.size(p.bytes), "size" to OfflineText.size(p.total.takeIf { it > 0 } ?: e.size))
                        else -> OfflineText.size(e.size)
                    }
                    DownloadRow(
                        e.item, OfflineText.name(e.item), line, progress = p?.percent?.div(100f) ?: 0f, paused = e.state == OfflineState.Paused,
                        modifier = if (e == view.coming.first()) Modifier.focusRequester(first) else Modifier,
                        onClick = {
                            when (e.state) {
                                OfflineState.Paused -> engine.resume(e.downloadId)
                                OfflineState.Downloading, OfflineState.Queued -> engine.pause(e.downloadId)
                                else -> Unit
                            }
                        },
                        onRemove = { removing = OfflineText.name(e.item) to setOf(e.itemId) },
                    )
                }
            }
            if (view.failed.isNotEmpty()) {
                items(view.failed, key = { "f" + it.itemId }) { e ->
                    DownloadRow(
                        e.item, OfflineText.name(e.item), t("Couldn't download · OK tries again"), warn = true,
                        modifier = if (view.coming.isEmpty() && e == view.failed.first()) Modifier.focusRequester(first) else Modifier,
                        onClick = { scope.launch { OfflineDownloads.retry(context, session, e) } },
                        onRemove = { removing = OfflineText.name(e.item) to setOf(e.itemId) },
                    )
                }
            }
            if (view.shows.isNotEmpty() || view.movies.isNotEmpty()) {
                item(key = "here") { Title(t("On this TV"), Modifier.padding(top = 18.bp)) }
                val firstSaved = view.coming.isEmpty() && view.failed.isEmpty()
                items(view.shows, key = { "s" + it.series.id }) { s ->
                    val size = s.episodes.sumOf { it.size }
                    val smart = s.episodes.any { it.smart }
                    DownloadRow(
                        s.series, s.series.name.orEmpty(),
                        listOfNotNull(tn(s.episodes.size, "{n} episode", "{n} episodes"), OfflineText.size(size), t("Smart Download").takeIf { smart }).joinToString(" · "),
                        modifier = if (firstSaved && s == view.shows.first()) Modifier.focusRequester(first) else Modifier,
                        onClick = { onOpen(s.series) },
                        onRemove = { removing = s.series.name.orEmpty() to s.episodes.map { it.itemId }.toSet() },
                    )
                }
                items(view.movies, key = { "m" + it.itemId }) { e ->
                    DownloadRow(
                        e.item, e.item.name.orEmpty(), movieLine(core.offline.progressOf(key, e.id)?.played == true, e, device.removeWatchedDays),
                        modifier = if (firstSaved && view.shows.isEmpty() && e == view.movies.first()) Modifier.focusRequester(first) else Modifier,
                        onClick = { onOpen(e.item) },
                        onRemove = { removing = e.item.name.orEmpty() to setOf(e.itemId) },
                    )
                }
            }
        }
    }
    removing?.let { (name, ids) ->
        TvAskDialog(
            t("Remove {title} from this TV?", "title" to name), t("You can download it again later. Where you stopped stays."), t("Remove"),
            onConfirm = {
                removing = null
                scope.launch { OfflineDownloads.remove(context, key, ids) }
            },
            onDismiss = { removing = null },
        )
    }
    LaunchedEffect(Unit) { first.focusSoon() }
}

private fun movieLine(watched: Boolean, e: OfflineEntry, removeDays: Int): String = listOfNotNull(
    e.item.productionYear?.toString(),
    OfflineText.quality(e.quality),
    OfflineText.size(e.size),
    if (watched && removeDays > 0) t("watched") else null,
    t("Smart Download").takeIf { e.smart },
).joinToString(" · ")

@Composable
private fun Title(text: String, modifier: Modifier = Modifier) {
    SText(text, modifier, size = 24.bsp, weight = 800, color = SeedyColors.White)
}

/** One download: its picture, name and line (a bar while it comes); OK does [onClick], the trash asks to remove it. */
@Composable
private fun DownloadRow(
    item: BaseItemDto,
    name: String,
    line: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    paused: Boolean = false,
    warn: Boolean = false,
) {
    val viewer = LocalViewer.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
        TvPressable(onClick, modifier.weight(1f)) { f ->
            Row(
                Modifier.focusScale(f, 1.01f).clip(RoundedCornerShape(20.bp)).background(if (f) SeedyColors.Inverse else Color.White.copy(alpha = 0.05f)).padding(14.bp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.bp),
            ) {
                Box(Modifier.width(200.bp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.bp)).background(SeedyColors.Surface)) {
                    Artwork(viewer.images?.landscape(item, 400, viewer.episodeImages), Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.bp)) {
                    SText(name, size = 23.bsp, weight = 800, color = if (f) SeedyColors.InkInverse else SeedyColors.White, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bp)) {
                        if (warn) SIcon(OfflineIcons.Retry, size = 18.bp, color = SeedyColors.Danger, stroke = 2.4f)
                        SText(line, size = 18.bsp, color = if (f) Color(0xFF4A4A4A) else SeedyColors.Text2, maxLines = 1)
                    }
                    if (progress != null) TvBar(progress, Modifier.padding(top = 6.bp).width(520.bp), paused)
                }
            }
        }
        TvPressable(onRemove) { f ->
            Box(
                Modifier.focusScale(f, 1.06f).focusRing(f, radius = 18.bp, gap = 4.bp, ring = 4.bp).size(66.bp).clip(RoundedCornerShape(18.bp))
                    .background(if (f) SeedyColors.Inverse else Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) { SIcon(WebIcons.Trash, size = 26.bp, color = if (f) SeedyColors.InkInverse else SeedyColors.Text2, stroke = 2.2f) }
        }
    }
}
