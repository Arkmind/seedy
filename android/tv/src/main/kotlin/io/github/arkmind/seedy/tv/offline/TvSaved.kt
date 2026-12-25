package io.github.arkmind.seedy.tv.offline

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.feature.DetailsViewModel
import io.github.arkmind.seedy.core.format.isVirtual
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.settings.Choice
import io.github.arkmind.seedy.player.offline.DownloadQuality
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.tv.parts.TvButton
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.settings.TvChoiceRow
import io.github.arkmind.seedy.ui.components.Overlay
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** The details page's Download button on the TV, and what each episode card shows. */
class TvSavedUi(
    val label: String,
    val icon: IconDef,
    val onClick: () -> Unit,
    /** An episode's download: its state and how far it got (0–1). */
    val episode: (BaseItemDto) -> Pair<OfflineState, Float>? = { null },
    /** Offline: only what's saved plays, the rest is faded. */
    val offline: Boolean = false,
    /** Offline: "3 of 10 episodes are on this TV". */
    val note: String? = null,
)

/** The details page's downloads: the button, the Download dialog and "Remove from this TV?". */
@Stable
class TvSaved {
    /**
     * What the page's buttons show and do. Not state: it's made anew each time the page composes and read right after,
     * so as state it would make the page compose again, every frame for as long as it's open.
     */
    var ui: TvSavedUi? = null
        internal set
    var message: String? by mutableStateOf(null)
    internal var choice by mutableStateOf<TvDownloadChoice?>(null)
    internal var removing by mutableStateOf<Pair<String, Set<String>>?>(null)
    internal var onPick: (List<BaseItemDto>, DownloadQuality) -> Unit = { _, _ -> }
    internal var onRemove: (Set<String>) -> Unit = {}

    @Composable
    fun Dialogs(returnFocus: () -> Unit = {}) {
        choice?.let { c ->
            TvDownloadDialog(c, onDownload = { items, q -> choice = null; onPick(items, q); returnFocus() }, onDismiss = { choice = null; returnFocus() })
        }
        removing?.let { (name, ids) ->
            TvAskDialog(
                t("Remove {title} from this TV?", "title" to name), t("You can download it again later. Where you stopped stays."), t("Remove"),
                onConfirm = { removing = null; onRemove(ids); returnFocus() }, onDismiss = { removing = null; returnFocus() },
            )
        }
    }
}

/** What the Download dialog offers: a movie or an episode alone ([single]), or a season's next, the rest of it. */
class TvDownloadChoice(val name: String, val sub: String?, val next: List<BaseItemDto> = emptyList(), val rest: List<BaseItemDto> = emptyList(), val single: List<BaseItemDto>? = null)

/**
 * The details page's downloads for [state]'s title (adapted from the phone's boards): Download asks for the quality
 * (and a show's episodes) when Settings › Downloads › Ask each time is on, else downloads straight away; then the
 * button follows it (64 %, Paused, On this TV, Try again).
 */
@Composable
fun rememberTvSaved(session: UserSession, state: DetailsViewModel.State, onDownloads: () -> Unit): TvSaved {
    val holder = remember { TvSaved() }
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val scope = rememberCoroutineScope()
    val key = remember(session) { OfflineSync.keyOf(session) }
    val all by core.offline.entries.collectAsStateWithLifecycle()
    val device by core.device.flow.collectAsStateWithLifecycle()
    // The downloads' engine (its cache, database and downloader) starts with the first download, not with the first page.
    val live = if (all[key].isNullOrEmpty()) emptyMap() else OfflineEngine.get(context).live.collectAsStateWithLifecycle().value
    val item = state.item
    val kind = item?.type
    if (item == null || (kind != BaseItemKind.MOVIE && kind != BaseItemKind.EPISODE && kind != BaseItemKind.SERIES && kind != BaseItemKind.VIDEO) || session.offline) {
        holder.ui = null
        return holder
    }
    val entries = all[key].orEmpty().associateBy { it.itemId }
    fun fraction(e: OfflineEntry) = live[e.downloadId]?.percent?.div(100f) ?: 0f

    fun add(items: List<BaseItemDto>, q: DownloadQuality) {
        if (items.isEmpty()) return
        holder.message = if (items.size == 1) t("Downloading {name}", "name" to OfflineText.name(items.first())) else tn(items.size, "Downloading {n} episode", "Downloading {n} episodes")
        scope.launch {
            if (OfflineDownloads.add(context, session, items, q) == 0) holder.message = t("Couldn't download {name}", "name" to OfflineText.name(items.first()))
        }
    }

    fun tap(it: BaseItemDto) {
        val e = entries[it.id.toString()]
        when (e?.state) {
            null -> if (device.downloadAsk) holder.choice = TvDownloadChoice(OfflineText.name(it), null, single = listOf(it)) else add(listOf(it), DownloadQuality.of(device.downloadQuality))
            OfflineState.Done -> holder.removing = OfflineText.name(it) to setOf(e.itemId)
            OfflineState.Downloading -> OfflineEngine.get(context).pause(e.downloadId)
            OfflineState.Paused -> OfflineEngine.get(context).resume(e.downloadId)
            OfflineState.Queued -> scope.launch { OfflineDownloads.remove(context, key, setOf(e.itemId)) }
            OfflineState.Failed -> scope.launch { OfflineDownloads.retry(context, session, e) }
        }
    }
    holder.onPick = ::add
    holder.onRemove = { ids -> scope.launch { OfflineDownloads.remove(context, key, ids) } }

    val eps = state.shownEpisodes.orEmpty().filter { !it.isVirtual }
    val title: OfflineEntry? = if (kind == BaseItemKind.SERIES) {
        val mine = entries.values.filter { it.seriesId == item.id.toString() }
        mine.firstOrNull { it.state == OfflineState.Downloading } ?: mine.firstOrNull { it.state == OfflineState.Queued }
            ?: mine.firstOrNull { it.done } ?: mine.firstOrNull { it.state == OfflineState.Paused }
    } else entries[item.id.toString()]
    val (label, icon) = when (title?.state) {
        null -> t("Download") to WebIcons.Download
        OfflineState.Queued -> t("Waiting") to WebIcons.Download
        OfflineState.Downloading -> "${(fraction(title) * 100).toInt()}%" to WebIcons.Download
        OfflineState.Paused -> t("Paused") to WebIcons.Download
        OfflineState.Done -> t("On this TV") to WebIcons.Check
        OfflineState.Failed -> t("Try again") to OfflineIcons.Retry
    }
    holder.ui = TvSavedUi(
        label = label,
        icon = icon,
        onClick = {
            if (kind != BaseItemKind.SERIES) tap(item)
            else {
                val saved = eps.filter { entries[it.id.toString()]?.let { e -> e.state != OfflineState.Failed } == true }.map { it.id }.toSet()
                val start = eps.indexOfFirst { it.id == state.target?.item?.id }.takeIf { it >= 0 }
                    ?: eps.indexOfFirst { it.userData?.played != true }.takeIf { it >= 0 } ?: 0
                val rest = eps.drop(start).filter { it.id !in saved }
                val next = rest.take(3)
                when {
                    rest.isEmpty() -> onDownloads()
                    !device.downloadAsk -> add(next, DownloadQuality.of(device.downloadQuality))
                    else -> holder.choice = TvDownloadChoice(
                        item.name.orEmpty(),
                        listOfNotNull(
                            state.selectedSeason?.name,
                            if (saved.isNotEmpty()) tn(saved.size, "{n} episode already on this TV", "{n} episodes already on this TV") else tn(eps.size, "{n} episode", "{n} episodes"),
                        ).joinToString(" · "),
                        next = next, rest = rest,
                    )
                }
            }
        },
        episode = { ep -> entries[ep.id.toString()]?.let { e -> e.state to fraction(e) } },
    )
    return holder
}

/** The TV dialogs' frame: the page dimmed, a panel at the top; the remote stays inside until it closes. */
@Composable
internal fun TvDialogFrame(onDismiss: () -> Unit, width: Int = 960, content: @Composable () -> Unit) = Overlay {
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(Color(0xC7050505))) {
        val shape = RoundedCornerShape(28.bp)
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 140.bp).width(width.bp)
                .shadow(50.bp, shape).border(2.bp, Color.White.copy(alpha = 0.06f), shape).clip(shape).background(Color(0xFF141414))
                .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
                .padding(40.bp),
            verticalArrangement = Arrangement.spacedBy(18.bp),
        ) { content() }
    }
}

/** A question with a confirm button (focused first) and Cancel. */
@Composable
fun TvAskDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = TvDialogFrame(onDismiss, width = 860) {
    val first = remember { FocusRequester() }
    SText(title, size = 34.bsp, weight = 900, color = SeedyColors.White)
    SText(body, size = 21.bsp, lineHeight = 1.45f, color = SeedyColors.Text2)
    Row(Modifier.padding(top = 10.bp), horizontalArrangement = Arrangement.spacedBy(16.bp)) {
        TvButton(confirm, onConfirm, Modifier.focusRequester(first), primary = true)
        TvButton(t("Cancel"), onDismiss)
    }
    LaunchedEffect(Unit) { first.focusSoon() }
}

/**
 * The phone's Download sheet for the remote: the episodes (Next 3, Rest of season) and the quality change with left
 * and right; the size and the room left on this TV; Download and Cancel.
 */
@Composable
fun TvDownloadDialog(choice: TvDownloadChoice, onDownload: (List<BaseItemDto>, DownloadQuality) -> Unit, onDismiss: () -> Unit) = TvDialogFrame(onDismiss) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val device by core.device.flow.collectAsStateWithLifecycle()
    var quality by remember { mutableStateOf(DownloadQuality.of(device.downloadQuality)) }
    var all by remember { mutableStateOf(false) }
    val items = choice.single ?: if (all || choice.next.isEmpty()) choice.rest else choice.next
    val bytes = items.sumOf { OfflineDownloads.bytes(it, quality) }
    val free by produceState(-1L) { value = OfflineEngine.get(context).storage().free }
    val first = remember { FocusRequester() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.bp)) {
        Box(Modifier.size(64.bp).clip(RoundedCornerShape(18.bp)).background(Color(0xFF242424)), contentAlignment = Alignment.Center) {
            SIcon(WebIcons.Download, size = 30.bp, color = SeedyColors.White, stroke = 2.2f)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.bp)) {
            SText(t("Download {title}", "title" to choice.name), size = 32.bsp, weight = 900, color = SeedyColors.White, maxLines = 1)
            SText(choice.sub ?: t("Watch it without a connection"), size = 19.bsp, color = SeedyColors.Text3, maxLines = 1)
        }
    }
    Column {
        if (choice.single == null && choice.next.isNotEmpty() && choice.rest.size > choice.next.size) {
            TvChoiceRow(
                t("Episodes"), null,
                listOf(Choice(false, tn(choice.next.size, "Next {n}", "Next {n}")), Choice(true, t("Rest of season · {n}", "n" to choice.rest.size))),
                all, { all = it }, focus = first,
            )
        }
        TvChoiceRow(
            t("Quality"), qualityLine(quality),
            DownloadQuality.entries.map { q -> Choice(q, OfflineText.quality(q.key) + " · " + OfflineText.size(items.sumOf { OfflineDownloads.bytes(it, q) })) },
            quality, { quality = it }, focus = if (choice.single != null || choice.next.isEmpty() || choice.rest.size <= choice.next.size) first else null,
        )
    }
    val short = free in 0 until bytes
    Row(Modifier.padding(horizontal = 24.bp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.bp)) {
        Box(Modifier.size(12.bp).clip(CircleShape).background(if (short) SeedyColors.Danger else SeedyColors.Ok))
        SText(
            when {
                free < 0 -> t("Uses {size}", "size" to OfflineText.size(bytes))
                short -> t("Needs {size} · only {free} left on this TV", "size" to OfflineText.size(bytes), "free" to OfflineText.size(free))
                else -> t("Uses {size} · {free} left on this TV", "size" to OfflineText.size(bytes), "free" to OfflineText.size(free))
            },
            size = 19.bsp, color = SeedyColors.Text2,
        )
    }
    Row(Modifier.padding(top = 6.bp), horizontalArrangement = Arrangement.spacedBy(16.bp)) {
        TvButton(
            if (items.size > 1) tn(items.size, "Download {n} episode", "Download {n} episodes") else t("Download"),
            { if (!short && items.isNotEmpty()) onDownload(items, quality) }, primary = true, icon = WebIcons.Download,
        )
        TvButton(t("Cancel"), onDismiss)
    }
    LaunchedEffect(Unit) { first.focusSoon() }
}

/** The quality's line, as the phone's sheet says it. */
private fun qualityLine(q: DownloadQuality): String = when (q) {
    DownloadQuality.Saver -> t("Smaller files, fine on a phone")
    DownloadQuality.High -> t("Sharp on most screens")
    DownloadQuality.Original -> t("The file as it is on the server")
}

/** An episode card's download mark: a check once it's on this TV, how far it got while it comes. */
@Composable
fun TvSavedMark(state: OfflineState, fraction: Float, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(10.bp)).background(SeedyColors.Bg.copy(alpha = 0.85f)).padding(horizontal = 12.bp, vertical = 4.bp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bp),
    ) {
        val (icon, text) = when (state) {
            OfflineState.Done -> WebIcons.Check to t("On this TV")
            OfflineState.Downloading -> WebIcons.Download to "${(fraction * 100).toInt()}%"
            OfflineState.Paused -> WebIcons.Download to t("Paused")
            OfflineState.Queued -> WebIcons.Download to t("Waiting")
            OfflineState.Failed -> OfflineIcons.Retry to t("Couldn't download")
        }
        SIcon(icon, size = 16.bp, color = if (state == OfflineState.Failed) SeedyColors.Danger else SeedyColors.Text, stroke = 2.6f)
        SText(text, size = 16.bsp, weight = 700, color = SeedyColors.Text, maxLines = 1)
    }
}

/** A thin bar under a download that's coming. */
@Composable
internal fun TvBar(fraction: Float, modifier: Modifier = Modifier, paused: Boolean = false) {
    Box(modifier.height(6.bp).clip(RoundedCornerShape(3.bp)).background(Color.White.copy(alpha = 0.16f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.bp).background(if (paused) SeedyColors.Text3 else SeedyColors.White))
    }
}
