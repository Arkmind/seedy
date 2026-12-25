package io.github.arkmind.seedy.tv.livetv

import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.session.UserSession
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import io.github.arkmind.seedy.core.feature.LiveTvViewModel
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.weekdayDate
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.livetv.LiveChannel
import io.github.arkmind.seedy.core.livetv.LiveTv
import io.github.arkmind.seedy.player.LivePreview
import io.github.arkmind.seedy.tv.browse.TvArrival
import io.github.arkmind.seedy.tv.browse.TvSpots
import io.github.arkmind.seedy.tv.browse.bringsIn
import io.github.arkmind.seedy.tv.browse.inTurn
import io.github.arkmind.seedy.tv.browse.rememberTvArrivals
import io.github.arkmind.seedy.tv.browse.rememberTvListState
import io.github.arkmind.seedy.tv.browse.rememberTvSpots
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.parts.NoFocusScroll
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.maybeFocus
import io.github.arkmind.seedy.tv.parts.rememberRowGlide
import io.github.arkmind.seedy.tv.parts.rememberSettled
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.components.ChannelLogo
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.TimerInfoDto
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

private val LiveRed = Color(0xFFD63C3C)
private val RecRed = Color(0xFFFF5C5C)
/** The guide's span across the screen: two hours, four half-hour columns. */
private const val SpanMinutes = 120


/** The page's, or the one the rail made as it rested here (TvApp's WarmPlace). */
@Composable
internal fun liveTvViewModel(session: UserSession, core: SeedyCore): LiveTvViewModel = viewModel { LiveTvViewModel(session, core.store) }

/** The rail's Live TV: board "Android TV · Live TV guide". */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun TvLiveTvPlace() {
    val session = currentSession()
    val core = checkNotNull(LocalCore.current)
    val nav = LocalTvNav.current
    val context = LocalContext.current
    val vm = liveTvViewModel(session, core)
    LaunchedEffect(vm) { vm.opened() }
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf(LivePreview(context, session, scope)) }
    // Back so soon that the guide never left: the channel's player had already put its preview away.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (preview.released) preview = LivePreview(context, session, scope) }
    DisposableEffect(preview) { onDispose { preview.release() } }

    var focused by remember { mutableStateOf<Pair<LiveChannel, BaseItemDto?>?>(null) }
    LaunchedEffect(focused?.first?.id, preview) { preview.show(focused?.first?.item) }

    TvGuide(
        state = state,
        focused = focused,
        previewPlayer = { ContentFrame(player = preview.exo, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) },
        previewPlaying = preview.state.collectAsStateWithLifecycle().value == LivePreview.State.Playing,
        onFocus = { c, p -> focused = c to p },
        onWatch = { c -> vm.watched(c.id); nav.play(c.item) },
        onRecord = vm::toggleRecord,
        onFavoritesOnly = vm::setFavoritesOnly,
        onDay = vm::setDay,
    )
}

/**
 * The guide. Each part gets only what it shows: a move composes the top of the page and the two cells it's between, and
 * time passing only what tells the time.
 */
@Composable
fun TvGuide(
    state: LiveTvViewModel.State,
    focused: Pair<LiveChannel, BaseItemDto?>?,
    previewPlayer: @Composable () -> Unit,
    previewPlaying: Boolean,
    onFocus: (LiveChannel, BaseItemDto?) -> Unit,
    onWatch: (LiveChannel) -> Unit,
    onRecord: (BaseItemDto) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    onDay: (LocalDate) -> Unit,
) {
    // Back from a channel, the remote is on its row again, however far down.
    val spots = rememberTvSpots<UUID>()
    // The same lists as long as what's in them is the same: they're asked for again every minute.
    val shown = remember(state.channels, state.favoritesOnly) { state.shown }
    val timers = remember(state.timers) { state.timers }
    Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
        GuideTop(focused, state.now, previewPlayer, previewPlaying)
        GuideFilters(state.favoritesOnly, state.day, onFavoritesOnly, onDay)
        GuideGrid(
            shown, state.programs, timers, state.day, state.windowStart, rememberUpdatedState(state.now), rememberUpdatedState(focused), spots,
            onFocus = onFocus, onWatch = onWatch, onRecord = onRecord,
        )
    }
    LaunchedEffect(shown.isNotEmpty()) {
        val first = shown.firstOrNull()?.id ?: return@LaunchedEffect
        // The channel has gone.
        if (shown.none { it.id == spots.last }) spots.last = first
        spots.focusSoon()
    }
}

/** The focused programme: muted preview and what's on. While a direction is held down, only where the remote stops. */
@Composable
private fun GuideTop(focused: Pair<LiveChannel, BaseItemDto?>?, now: LocalDateTime, previewPlayer: @Composable () -> Unit, previewPlaying: Boolean) {
    val picked by rememberSettled(quiet = 150) { focused }
    Row(Modifier.padding(start = RailInset, end = 96.bp, top = 54.bp), horizontalArrangement = Arrangement.spacedBy(48.bp)) {
        Box(Modifier.width(600.bp).aspectRatio(16f / 9f).clip(RoundedCornerShape(22.bp)).background(Color(0xFF0B120E))) {
            val program = picked?.second
            val images = LocalViewer.current.images
            Artwork((program?.let { images?.landscape(it, 720) } ?: picked?.first?.item?.let { images?.backdrop(it, 720) }), Modifier.matchParentSize(), placeholder = Color(0xFF0B120E))
            if (picked != null) Box(Modifier.matchParentSize().then(if (previewPlaying) Modifier else Modifier.size(0.bp))) { previewPlayer() }
            Row(
                Modifier.padding(18.bp).clip(RoundedCornerShape(10.bp)).background(LiveRed).padding(horizontal = 14.bp, vertical = 6.bp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bp),
            ) {
                Box(Modifier.size(8.bp).background(Color.White, CircleShape))
                SText(t("Live"), size = 18.bsp, weight = 800, tracking = 0.06f, color = Color.White, uppercase = true)
            }
            if (previewPlaying) {
                SText(
                    t("Muted preview"), Modifier.align(Alignment.BottomStart).padding(18.bp).clip(RoundedCornerShape(10.bp)).background(SeedyColors.ScrimSoft).padding(horizontal = 14.bp, vertical = 6.bp),
                    size = 18.bsp, weight = 700, color = SeedyColors.Text,
                )
            }
        }
        picked?.let { (c, p) -> ProgramDetails(c, p, now) }
    }
}

@Composable
private fun GuideFilters(favoritesOnly: Boolean, day: LocalDate, onFavoritesOnly: (Boolean) -> Unit, onDay: (LocalDate) -> Unit) {
    val accent = LocalAccent.current
    Row(
        Modifier.padding(start = RailInset, end = 96.bp, top = 440.bp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.bp),
    ) {
        Pill({ onFavoritesOnly(!favoritesOnly) }) { ink ->
            SIcon(if (favoritesOnly) AppIcons.HeartSolid else WebIcons.Heart, size = 22.bp, color = if (favoritesOnly) accent else ink)
            SText(if (favoritesOnly) t("Favorites") else t("All channels"), size = 19.bsp, weight = 700, color = ink)
        }
        Pill({ onDay(if (day == LocalDate.now()) LocalDate.now().plusDays(1) else LocalDate.now()) }) { ink ->
            SText(LiveTv.dayLabel(day), size = 19.bsp, weight = 700, color = ink)
            SIcon(WebIcons.ChevronDown, size = 20.bp, color = ink.copy(alpha = 0.7f), stroke = 2.4f)
        }
        Spacer(Modifier.weight(1f))
        SText(t("Channel up and down move a page at a time"), size = 18.bsp, color = SeedyColors.Text3)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuideGrid(
    shown: List<LiveChannel>,
    programs: Map<UUID, List<BaseItemDto>>,
    timers: List<TimerInfoDto>,
    day: LocalDate,
    windowStart: LocalDateTime,
    now: State<LocalDateTime>,
    focused: State<Pair<LiveChannel, BaseItemDto?>?>,
    spots: TvSpots<UUID>,
    onFocus: (LiveChannel, BaseItemDto?) -> Unit,
    onWatch: (LiveChannel) -> Unit,
    onRecord: (BaseItemDto) -> Unit,
) {
    // Five channels ready past each edge: a page up or down only scrolls to them.
    val list = rememberTvListState(370.bp)
    val glide = rememberRowGlide(list)
    val scope = rememberCoroutineScope()
    // A channel a frame: each has some eight programmes to make.
    val arrivals = rememberTvArrivals(each = 1)
    // Minutes past the window's start shown at the grid's left edge (moves when the remote goes past either side).
    val offset = remember { mutableLongStateOf(0L) }
    LaunchedEffect(windowStart) { offset.longValue = 0 }
    val nowMin = remember(windowStart, now) { derivedStateOf { Duration.between(windowStart, now.value).toMinutes() } }
    BoxWithConstraints(
        Modifier.padding(start = RailInset, end = 96.bp, top = 512.bp).fillMaxSize().clip(RoundedCornerShape(topStart = 22.bp, topEnd = 22.bp)).background(SeedyColors.Panel),
    ) {
        val area = maxWidth - 300.bp
        val perMinute = area / SpanMinutes.toFloat()
        Column {
            GuideHours(day, windowStart, perMinute, offset, nowMin)
            CompositionLocalProvider(LocalBringIntoViewSpec provides NoFocusScroll) {
                LazyColumn(
                    Modifier.fillMaxSize().bringsIn(arrivals).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val page = 5
                        when (e.key) {
                            Key.ChannelUp, Key.PageUp -> { scope.launch { glide.to((list.firstVisibleItemIndex - page).coerceAtLeast(0)) }; true }
                            Key.ChannelDown, Key.PageDown -> { scope.launch { glide.to((list.firstVisibleItemIndex + page).coerceAtMost((shown.size - 1).coerceAtLeast(0))) }; true }
                            else -> false
                        }
                    },
                    state = list,
                ) {
                    itemsIndexed(shown, key = { _, c -> c.id }) { index, c ->
                        TvArrival(arrivals, GuideRowRoom, first = spots.lands(c.id, shown.first().id)) {
                            // The programmes come after the channels, all at once: a row at a time here too.
                            val guide = arrivals.inTurn(programs[c.id])
                            GuideRow(
                                c = c, guide = guide, timers = timers, windowStart = windowStart, now = now, nowMin = nowMin, offset = offset, perMinute = perMinute,
                                focused = focused, firstFocus = spots.at(c.id),
                                onFocus = { p, start, end ->
                                    spots.last = c.id
                                    onFocus(c, p)
                                    // Keep the focused programme in view: past the right edge, start it at the left.
                                    val left = offset.longValue
                                    if (end <= left || start >= left + SpanMinutes || start < left) offset.longValue = start.coerceAtLeast(0)
                                    scope.launch { glide.to(index) }
                                },
                                onWatch = { onWatch(c) },
                                onRecord = onRecord,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The grid's first line: the day, the half hours and what time it is. The board's rows are 52 and 72 px plus a 2 px border under each. */
@Composable
private fun GuideHours(day: LocalDate, windowStart: LocalDateTime, perMinute: Dp, offset: LongState, nowMin: State<Long>) {
    Row(Modifier.fillMaxWidth().height(54.bp).drawBehind { drawLine(Color(0xFF1F1F1F), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 2.bp.toPx()) }) {
        Box(
            Modifier.width(300.bp).fillMaxHeight().drawBehind { drawLine(Color(0xFF1F1F1F), Offset(size.width - 1f, 0f), Offset(size.width - 1f, size.height), 2.bp.toPx()) }.padding(horizontal = 22.bp),
            contentAlignment = Alignment.CenterStart,
        ) { SText(weekdayDate(day), size = 18.bsp, weight = 800, color = SeedyColors.White) }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            val left = offset.longValue
            var m = (left / 30) * 30
            while (m < left + SpanMinutes) {
                val x = perMinute * (m - left).toFloat()
                Box(
                    Modifier.offset(x = x).fillMaxHeight().drawBehind { drawLine(Color(0xFF1F1F1F), Offset(0f, 0f), Offset(0f, size.height), 2.bp.toPx()) }.padding(start = 14.bp),
                    contentAlignment = Alignment.CenterStart,
                ) { SText(LiveTv.clockOf(windowStart.plusMinutes(m)), size = 17.bsp, weight = 700, color = SeedyColors.Text2) }
                m += 30
            }
            val at = nowMin.value
            if (at in left until left + SpanMinutes) {
                SText(
                    LiveTv.clockOf(windowStart.plusMinutes(at)),
                    Modifier.offset { IntOffset((perMinute * (at - left).toFloat() - 32.bp).roundToPx(), 10.bp.roundToPx()) }.clip(RoundedCornerShape(8.bp)).background(LocalAccent.current).padding(horizontal = 10.bp, vertical = 4.bp),
                    size = 18.bsp, weight = 800, color = SeedyColors.InkInverse,
                )
            }
        }
    }
}

@Composable
private fun Pill(onClick: () -> Unit, content: @Composable (Color) -> Unit) {
    TvPressable(onClick) { f ->
        val ink = if (f) SeedyColors.InkInverse else SeedyColors.White
        Row(
            Modifier.height(52.bp).focusRing(f, radius = 15.bp, gap = 4.bp, ring = 4.bp).clip(RoundedCornerShape(15.bp))
                .background(if (f) SeedyColors.Inverse else Color.White.copy(alpha = 0.1f)).padding(horizontal = 20.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.bp),
        ) { content(ink) }
    }
}

@Composable
private fun ProgramDetails(c: LiveChannel, p: BaseItemDto?, now: LocalDateTime) {
    Column(Modifier.padding(top = 8.bp), verticalArrangement = Arrangement.spacedBy(16.bp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
            ChannelLogo(c.item, 48.bp, 13.bp, 17.bsp)
            SText("${c.number} · ${c.label}", size = 21.bsp, weight = 700, color = SeedyColors.Text, maxLines = 1)
        }
        SText(p?.let(LiveTv::programTitle) ?: c.label, size = 44.bsp, weight = 900, lineHeight = 1.05f, color = SeedyColors.White, maxLines = 2)
        if (p != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.bp)) {
                SText(join(LiveTv.categoryOf(p), LiveTv.timeRange(p)), size = 19.bsp, color = SeedyColors.Text2)
                if (LiveTv.isAiring(p, now)) {
                    Box(Modifier.size(260.bp, 8.bp).clip(RoundedCornerShape(4.bp)).background(SeedyColors.Surface2)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(LiveTv.fraction(p, now)).background(Color.White))
                    }
                    SText(LiveTv.leftLabel(p, now), size = 19.bsp, weight = 700, color = SeedyColors.Text)
                }
            }
            p.overview?.let { SText(it, Modifier.width(860.bp), size = 21.bsp, lineHeight = 1.5f, color = SeedyColors.TextHero, maxLines = 2) }
        }
        SText(t("OK to watch · hold OK to record"), size = 18.bsp, color = SeedyColors.Text3)
    }
}

/** A programme in a channel's row: its place in the list, and when it starts and ends (minutes into the guide). */
private data class GuideCell(val index: Int, val program: BaseItemDto, val start: Long, val end: Long)

private fun guideCells(programs: List<BaseItemDto>, from: LocalDateTime): List<GuideCell> = programs.mapIndexedNotNull { i, p ->
    val start = p.startDate?.let { Duration.between(from, it).toMinutes() } ?: return@mapIndexedNotNull null
    val end = p.endDate?.let { Duration.between(from, it).toMinutes() } ?: return@mapIndexedNotNull null
    if (end <= 0) null else GuideCell(i, p, start.coerceAtLeast(0), end)
}

/** The cells to draw at [offset]: those in view, and two more each way for the remote to move to. */
private fun nearCells(cells: List<GuideCell>, offset: Long): IntRange {
    val first = cells.indexOfFirst { it.end > offset }.let { if (it < 0) cells.size else it }
    val last = cells.indexOfLast { it.start < offset + SpanMinutes }
    return (minOf(first, last + 1) - 2)..(maxOf(last, first - 1) + 2)
}

/** A channel's row, the line under it: all there is of it until it's made. */
private val GuideRowRoom = Modifier.fillMaxWidth().height(74.bp)
    .drawBehind { drawLine(SeedyColors.Row, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 2.bp.toPx()) }

@Composable
private fun GuideRow(
    c: LiveChannel,
    /** The channel's programmes, null or empty while there are none. */
    guide: List<BaseItemDto>?,
    timers: List<TimerInfoDto>,
    windowStart: LocalDateTime,
    now: State<LocalDateTime>,
    nowMin: State<Long>,
    offset: LongState,
    perMinute: Dp,
    focused: State<Pair<LiveChannel, BaseItemDto?>?>,
    firstFocus: FocusRequester,
    onFocus: (BaseItemDto?, Long, Long) -> Unit,
    onWatch: () -> Unit,
    onRecord: (BaseItemDto) -> Unit,
) {
    val accent = LocalAccent.current
    val programs = remember(guide, c) { guide.orEmpty().ifEmpty { listOfNotNull(c.current) } }
    val cells = remember(programs, windowStart) { guideCells(programs, windowStart) }
    // The cells airing: the clock moves every 15 s, these seldom.
    val airing = remember(cells, now) { derivedStateOf { cells.indices.filter { LiveTv.isAiring(cells[it].program, now.value) } } }
    Row(GuideRowRoom) {
        val lit = remember(c.id, focused) { derivedStateOf { focused.value?.let { (channel, p) -> p != null && channel.id == c.id } == true } }
        Row(
            Modifier.width(300.bp).fillMaxHeight()
                .drawBehind {
                    if (lit.value) drawRect(Color(0xFF1A1A1A))
                    drawLine(Color(0xFF1F1F1F), Offset(size.width - 1f, 0f), Offset(size.width - 1f, size.height), 2.bp.toPx())
                }.padding(horizontal = 18.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.bp),
        ) {
            SText(c.number, Modifier.width(36.bp), size = 17.bsp, weight = 700, color = SeedyColors.Text3, maxLines = 1)
            ChannelLogo(c.item, 46.bp, 12.bp, 16.bsp)
            SText(c.label, size = 19.bsp, weight = 700, color = SeedyColors.White, maxLines = 1)
        }
        // Coming in from the row above or below, the remote lands on what's airing now.
        val airingCell = remember { FocusRequester() }
        Box(
            Modifier.weight(1f).fillMaxHeight().clipToBounds()
                .focusProperties { if (airing.value.isNotEmpty()) onEnter = { airingCell.requestFocus() } }
                .focusGroup(),
        ) {
            if (programs.isEmpty()) {
                // No guide data for this channel: one cell across, so it can still be watched.
                TvPressable(
                    onWatch,
                    Modifier.fillMaxSize().padding(start = 3.bp, end = 3.bp, top = 6.bp, bottom = 8.bp).maybeFocus(firstFocus)
                        .onFocusChanged { if (it.isFocused) onFocus(null, offset.longValue, offset.longValue + SpanMinutes) },
                ) { f ->
                    Box(
                        Modifier.fillMaxSize().clip(RoundedCornerShape(12.bp)).background(if (f) SeedyColors.Inverse else SeedyColors.Row).padding(horizontal = 16.bp),
                        contentAlignment = Alignment.CenterStart,
                    ) { SText(t("No guide information"), size = 19.bsp, weight = 700, color = if (f) SeedyColors.InkInverse else SeedyColors.Text2, maxLines = 1) }
                }
            }
            GuideCells(c.id, programs.size == 1, cells, airing, timers, offset, perMinute, firstFocus, airingCell, onFocus, onWatch, onRecord)
            // What has aired is dimmed; the accent line is now.
            Box(
                Modifier.matchParentSize().drawBehind {
                    val left = offset.longValue
                    val at = nowMin.value
                    if (at <= left) return@drawBehind
                    val w = (perMinute * (at - left).coerceAtMost(SpanMinutes.toLong()).toFloat()).toPx()
                    drawRect(Color(0x800E0E0E), size = Size(w, size.height))
                    if (at < left + SpanMinutes) drawRect(accent, Offset(w - 1.bp.toPx(), 0f), Size(3.bp.toPx(), size.height))
                },
            )
        }
    }
}

/** A channel's programmes, each as wide as it's long. The grid moving sideways only places them elsewhere. */
@Composable
private fun GuideCells(
    channel: UUID,
    alone: Boolean,
    cells: List<GuideCell>,
    airing: State<List<Int>>,
    timers: List<TimerInfoDto>,
    offset: LongState,
    perMinute: Dp,
    firstFocus: FocusRequester,
    airingCell: FocusRequester,
    onFocus: (BaseItemDto?, Long, Long) -> Unit,
    onWatch: () -> Unit,
    onRecord: (BaseItemDto) -> Unit,
) {
    val near by remember(cells, offset) { derivedStateOf { nearCells(cells, offset.longValue) } }
    val onNow = airing.value
    for ((at, cell) in cells.withIndex()) {
        val airs = at in onNow
        // The rest of the day waits until the remote gets near it. What's airing stays: the remote comes back to it.
        if (at !in near && !airs) continue
        // What's airing keeps one cell as it changes (and as the day's programmes come in): the remote stays on it.
        key(if (airs || alone) channel else cell.program.id) {
            GuideCellBox(
                cell, airs, recording = LiveTv.recState(cell.program, timers) != null,
                modifier = Modifier.offset { IntOffset((perMinute * (cell.start - offset.longValue).toFloat()).roundToPx(), 0) }
                    .width(perMinute * (cell.end - cell.start).toFloat()).fillMaxHeight().padding(start = 3.bp, end = 3.bp, top = 6.bp, bottom = 8.bp)
                    .maybeFocus(if (cell.index == 0) firstFocus else null)
                    .then(if (airs) Modifier.focusRequester(airingCell) else Modifier),
                onFocus = onFocus, onWatch = onWatch, onRecord = onRecord,
            )
        }
    }
}

/** One programme. OK watches the channel, whichever programme is under the remote; holding OK records that one. */
@Composable
private fun GuideCellBox(
    cell: GuideCell,
    airing: Boolean,
    recording: Boolean,
    modifier: Modifier,
    onFocus: (BaseItemDto?, Long, Long) -> Unit,
    onWatch: () -> Unit,
    onRecord: (BaseItemDto) -> Unit,
) {
    val p = cell.program
    var longPressed by remember { mutableStateOf(false) }
    TvPressable(
        onClick = onWatch,
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocus(p, cell.start, cell.end) }
            .onPreviewKeyEvent { e ->
                val center = e.key == Key.DirectionCenter || e.key == Key.Enter
                when {
                    center && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 1 -> { longPressed = true; onRecord(p); true }
                    center && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 1 -> true
                    center && e.type == KeyEventType.KeyUp && longPressed -> { longPressed = false; true }
                    else -> false
                }
            },
    ) { f ->
        // Another programme came into the cell under the remote: the top of the page follows.
        if (f) LaunchedEffect(p.id) { onFocus(p, cell.start, cell.end) }
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(12.bp))
                .background(if (f) SeedyColors.Inverse else if (airing) Color(0xFF232323) else SeedyColors.Row)
                .padding(horizontal = 16.bp),
            verticalArrangement = Arrangement.spacedBy(2.bp, Alignment.CenterVertically),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bp)) {
                if (recording) Box(Modifier.size(10.bp).background(RecRed, CircleShape))
                SText(LiveTv.programTitle(p), size = 19.bsp, weight = 700, color = if (f) SeedyColors.InkInverse else SeedyColors.White, maxLines = 1)
            }
            SText(LiveTv.timeRange(p), size = 15.bsp, color = if (f) Color(0xFF4A4A4A) else SeedyColors.Text3, maxLines = 1)
        }
    }
}
