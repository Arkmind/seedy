package io.github.arkmind.seedy.mobile.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.feature.DetailsViewModel
import io.github.arkmind.seedy.core.format.isVirtual
import io.github.arkmind.seedy.core.format.runtime
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.mobile.browse.BottomSheet
import io.github.arkmind.seedy.mobile.details.SavedUi
import io.github.arkmind.seedy.mobile.nav.LocalMobileNav
import io.github.arkmind.seedy.mobile.nav.Route
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.player.offline.DownloadQuality
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** The details page's downloads: what its buttons show and do, and the sheets they open. */
@Stable
class SavedDetails {
    /**
     * What the page's buttons show and do. Not state: it's made anew each time the page composes and read right after,
     * so as state it would make the page compose again, every frame for as long as it's open.
     */
    var ui: SavedUi? = null
        internal set
    internal var choice by mutableStateOf<DownloadChoice?>(null)
    internal var removing by mutableStateOf<Pair<String, Set<String>>?>(null)
    internal var onPick: (List<BaseItemDto>, DownloadQuality) -> Unit = { _, _ -> }
    internal var onRemove: (Set<String>) -> Unit = {}

    /** The Download sheet and "Remove from this phone?", when open. */
    @Composable
    fun Sheets() {
        choice?.let { c -> DownloadSheet(c, onDownload = { items, q -> choice = null; onPick(items, q) }, onDismiss = { choice = null }) }
        removing?.let { (name, ids) -> RemoveSheet(name, onRemove = { removing = null; onRemove(ids) }, onDismiss = { removing = null }) }
    }
}

/**
 * The details page's downloads for [state]'s title: the Download button (the sheet when Settings › Ask each time is
 * on, else straight away at the chosen quality), each episode's button (download, pause, resume, remove), "Remove
 * from this phone?".
 */
@Composable
fun rememberSaved(session: UserSession, state: DetailsViewModel.State, say: (String) -> Unit): SavedDetails {
    val holder = remember { SavedDetails() }
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val nav = LocalMobileNav.current
    val scope = rememberCoroutineScope()
    val key = remember(session) { OfflineSync.keyOf(session) }
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val device by core.device.flow.collectAsStateWithLifecycle()
    val engine = remember { OfflineEngine.get(context) }
    val live by engine.live.collectAsStateWithLifecycle()
    val item = state.item
    val kind = item?.type
    if (item == null || (kind != BaseItemKind.MOVIE && kind != BaseItemKind.EPISODE && kind != BaseItemKind.SERIES && kind != BaseItemKind.VIDEO) || session.offline) {
        holder.ui = null
        return holder
    }
    val entries = all[key].orEmpty().associateBy { it.itemId }
    fun stateOf(e: OfflineEntry?): SavedState = when {
        e == null -> SavedState(null)
        else -> SavedState(e.state, live[e.downloadId]?.percent?.div(100f) ?: 0f)
    }

    fun add(items: List<BaseItemDto>, q: DownloadQuality) {
        if (items.isEmpty()) return
        val waits = device.downloadWifiOnly && unmetered(context) == false
        say(
            when {
                waits && items.size == 1 -> t("{name} downloads once you're on Wi-Fi", "name" to OfflineText.name(items.first()))
                waits -> tn(items.size, "{n} episode downloads once you're on Wi-Fi", "{n} episodes download once you're on Wi-Fi")
                items.size == 1 -> t("Downloading {name}", "name" to OfflineText.name(items.first()))
                else -> tn(items.size, "Downloading {n} episode", "Downloading {n} episodes")
            },
        )
        scope.launch {
            val n = OfflineDownloads.add(context, session, items, q)
            if (n == 0) say(t("Couldn't download {name}", "name" to OfflineText.name(items.first())))
        }
    }

    /** One title: the sheet (quality only) or straight away. */
    fun one(ep: BaseItemDto) {
        if (device.downloadAsk) holder.choice = DownloadChoice(OfflineText.name(ep), ep.runtime.takeIf { it.isNotEmpty() }, single = listOf(ep))
        else add(listOf(ep), DownloadQuality.of(device.downloadQuality))
    }

    fun remove(name: String, ids: Set<String>) {
        holder.removing = name to ids
    }

    fun tapEntry(it: BaseItemDto) {
        val e = entries[it.id.toString()]
        when (e?.state) {
            null -> one(it)
            OfflineState.Done -> remove(OfflineText.name(it), setOf(e.itemId))
            OfflineState.Downloading -> engine.pause(e.downloadId)
            OfflineState.Paused -> engine.resume(e.downloadId)
            OfflineState.Queued -> scope.launch { OfflineDownloads.remove(context, key, setOf(e.itemId)) }
            OfflineState.Failed -> scope.launch { OfflineDownloads.retry(context, session, e) }
        }
    }

    holder.onPick = ::add
    holder.onRemove = { ids -> scope.launch { OfflineDownloads.remove(context, key, ids) } }

    val eps = state.shownEpisodes.orEmpty().filter { !it.isVirtual }
    val title: SavedState = if (kind == BaseItemKind.SERIES) {
        val mine = entries.values.filter { it.seriesId == item.id.toString() }
        val going = mine.firstOrNull { it.state == OfflineState.Downloading }
        when {
            going != null -> stateOf(going)
            mine.any { it.state == OfflineState.Queued } -> SavedState(OfflineState.Queued)
            mine.any { it.done } -> SavedState(OfflineState.Done)
            mine.any { it.state == OfflineState.Paused } -> SavedState(OfflineState.Paused)
            else -> SavedState(null)
        }
    } else stateOf(entries[item.id.toString()])

    holder.ui = SavedUi(
        title = title,
        episode = { ep ->
            val e = entries[ep.id.toString()]
            val s = stateOf(e)
            val pct = "${(s.fraction * 100).toInt()}%"
            val meta = when (e?.state) {
                OfflineState.Downloading -> listOf(ep.runtime, t("downloading {pct}", "pct" to pct))
                OfflineState.Queued -> listOf(ep.runtime, t("waiting to download"))
                OfflineState.Paused -> listOf(ep.runtime, t("download paused"))
                OfflineState.Failed -> listOf(ep.runtime, t("couldn't download"))
                else -> null
            }?.filter { it.isNotEmpty() }?.joinToString(" · ")
            s.copy(meta = meta)
        },
        onTitle = {
            if (kind != BaseItemKind.SERIES) tapEntry(item)
            else {
                val season = state.selectedSeason
                val saved = eps.filter { entries[it.id.toString()]?.let { e -> e.state != OfflineState.Failed } == true }.map { it.id }.toSet()
                val start = eps.indexOfFirst { it.id == state.target?.item?.id }.takeIf { it >= 0 }
                    ?: eps.indexOfFirst { it.userData?.played != true }.takeIf { it >= 0 } ?: 0
                val rest = eps.drop(start).filter { it.id !in saved }
                val next = rest.take(3)
                if (rest.isEmpty() && eps.none { it.id !in saved }) {
                    nav.go(Route.Downloads)
                } else if (!device.downloadAsk && next.isNotEmpty()) {
                    add(next, DownloadQuality.of(device.downloadQuality))
                } else {
                    val here = saved.size
                    holder.choice = DownloadChoice(
                        name = item.name.orEmpty(),
                        sub = listOfNotNull(
                            season?.name,
                            if (here > 0) tn(here, "{n} episode already on this phone", "{n} episodes already on this phone") else tn(eps.size, "{n} episode", "{n} episodes"),
                        ).joinToString(" · "),
                        next = next, rest = rest, all = eps.filter { it.id !in saved },
                    )
                }
            }
        },
        onEpisode = ::tapEntry,
    )
    return holder
}

/** "Remove … from this phone?" with Remove and Cancel. */
@Composable
fun RemoveSheet(name: String, onRemove: () -> Unit, onDismiss: () -> Unit) {
    BottomSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SText(t("Remove {title} from this phone?", "title" to name), size = 17.sp, weight = 800, color = SeedyColors.White)
            SText(t("You can download it again later. Where you stopped stays."), size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Text2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF262626)).tap(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    SText(t("Cancel"), size = 14.sp, weight = 700, color = SeedyColors.White)
                }
                Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(SeedyColors.Inverse).tap(onClick = onRemove), contentAlignment = Alignment.Center) {
                    SText(t("Remove"), size = 14.sp, weight = 800, color = SeedyColors.InkInverse)
                }
            }
        }
    }
}
