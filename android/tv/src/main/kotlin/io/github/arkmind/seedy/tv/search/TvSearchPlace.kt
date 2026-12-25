package io.github.arkmind.seedy.tv.search

import io.github.arkmind.seedy.tv.remote.AskingForText
import io.github.arkmind.seedy.tv.remote.LocalTvScreen
import kotlinx.coroutines.flow.filterNotNull
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextAlign
import io.github.arkmind.seedy.core.format.nameInitials
import io.github.arkmind.seedy.core.format.starRating
import io.github.arkmind.seedy.tv.parts.TvBigButton
import io.github.arkmind.seedy.tv.requests.openSeerr
import io.github.arkmind.seedy.ui.components.Medu
import io.github.arkmind.seedy.ui.components.MeduMood
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import io.github.arkmind.seedy.core.browse.Hit
import io.github.arkmind.seedy.core.browse.HitKind
import io.github.arkmind.seedy.core.browse.marks
import io.github.arkmind.seedy.core.browse.rowMeta
import io.github.arkmind.seedy.core.feature.SearchViewModel
import io.github.arkmind.seedy.core.format.duration
import io.github.arkmind.seedy.core.format.episodeShort
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.remainingSeconds
import io.github.arkmind.seedy.core.format.seasonsLabel
import io.github.arkmind.seedy.core.format.ticksToSeconds
import io.github.arkmind.seedy.core.format.timeLeft
import io.github.arkmind.seedy.core.format.yearRange
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.seedy.SeerrItem
import io.github.arkmind.seedy.core.seedy.tmdbImage
import io.github.arkmind.seedy.tv.browse.tvQuickHold
import io.github.arkmind.seedy.tv.browse.TvTab
import io.github.arkmind.seedy.tv.browse.ringRoom
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusScale
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.tv.shell.RailInset
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.NotoLineRatio
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.cssLineBox
import io.github.arkmind.seedy.ui.theme.currentSession
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** Board "Android TV · Search". */
@Composable
fun TvSearchPlace() {
    val session = currentSession()
    val nav = LocalTvNav.current
    val vm = viewModel { SearchViewModel(session, channels = true) }
    val state by vm.state.collectAsStateWithLifecycle()
    // A phone typing on the TV (its "Remote · typing on the TV"): what it typed fills the search, and the phone sees
    // that Search asks for text, what's typed and the title focused here.
    val screen = LocalTvScreen.current
    val focused = remember { mutableStateOf<BaseItemDto?>(null) }
    if (screen != null) {
        LaunchedEffect(screen) { screen.text.filterNotNull().collect { vm.setText(it); screen.text.value = null } }
        AskingForText(state.text, focused)
    }
    // The mic button: Android's speech recognizer, when the TV has one.
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(vm::setText)
    }
    // Kept, so the keyboard and the results only follow what changes in them.
    val actions = remember(vm, nav, voice) {
        TvSearchActions(
            onText = vm::setText,
            onEdit = { edit -> vm.setText(edit(vm.state.value.text)) },
            onMic = {
                try {
                    voice.launch(
                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_PROMPT, t("Say a title")),
                    )
                } catch (_: ActivityNotFoundException) {
                }
            },
            onOpen = { vm.remember(); nav.open(it) },
            onFocus = { focused.value = it },
            onSeerr = vm::askSeerr,
            onSeerrTitle = { s -> vm.remember(); nav.openSeerr(s.mediaType, s.tmdbId, s.jellyfinItemId) },
        )
    }
    TvSearchScreen(state, actions)
}

/** Reads [focused] by itself: each move in the results would compose the whole page again. */
@Composable
private fun AskingForText(text: String, focused: State<BaseItemDto?>) = AskingForText(text, focused.value?.id?.toString())

class TvSearchActions(
    val onText: (String) -> Unit = {},
    /** The keyboard changes what's typed. */
    val onEdit: ((String) -> String) -> Unit = {},
    val onMic: () -> Unit = {},
    val onOpen: (BaseItemDto) -> Unit = {},
    /** A result got the remote's focus. */
    val onFocus: (BaseItemDto) -> Unit = {},
    val onSeerr: () -> Unit = {},
    val onSeerrTitle: (SeerrItem) -> Unit = {},
)

/** Where the results start, right of the keyboard. */
private val ResultsLeft = 864.bp

/**
 * The query over the remote's keyboard (and the mic) on the left; on the right the top hit, the next three results,
 * episodes and channels, and "Not here? Find it on Seerr".
 */
@Composable
fun TvSearchScreen(state: SearchViewModel.State, actions: TvSearchActions, keyboard: TvKeyboardState = remember { TvKeyboardState() }) {
    // Nothing found: Medu says so; "Request it on Seerr" swaps in Seerr's titles.
    var seerrList by remember(state.query) { mutableStateOf(false) }
    val firstPoster = remember { FocusRequester() }
    val r = state.results?.takeIf { !state.idle }
    val nothing = r != null && r.isEmpty && !seerrList
    // Medu's buttons sit lower than the keyboard: Right from its edge goes straight to them.
    val firstButton = remember { FocusRequester() }
    // Asked as the remote moves: results coming and going while typing don't compose the keyboard's 32 keys again.
    val nothingNow by rememberUpdatedState(nothing)
    val rightOut = remember { { firstButton.takeIf { nothingNow } } }
    // Seerr is asked: the button pressed leaves the page, so the remote waits on an unseen spot until the posters are
    // there (with nothing to hold it, it would land on the rail and open it).
    var asking by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    val waitingSpot = remember { FocusRequester() }
    val askSeerr: () -> Unit = {
        asking = true
        waitingSpot.requestFocus()
        if (state.seerr == null) actions.onSeerr()
    }
    // Left from the results goes back to the key last used: lower than the keyboard, only the rail is level with them.
    val backToKeyboard = Modifier.focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Left) keyboard.focus.requestFocus() } }.focusGroup()
    // Right looks for groups by where they start, so this one starts at the results, not at the page's edge; as tall as the
    // page, it's level with every key.
    val beside = Modifier.padding(start = ResultsLeft, end = 96.bp, top = 96.bp).fillMaxSize().then(backToKeyboard)
    // What's pressed leaves the page with the text it changes (a genre, "Clear search"): the remote goes to the keyboard first.
    val search: (String) -> Unit = { keyboard.focus.requestFocus(); actions.onText(it) }
    Box(Modifier.fillMaxSize().background(SeedyColors.Bg).typesWith(actions.onEdit)) {
        Box(
            Modifier.padding(start = ResultsLeft, top = 96.bp).size(1.bp).focusRequester(waitingSpot).onFocusChanged { waiting = it.isFocused }
                .focusProperties { canFocus = asking }.focusable(),
        )
        Column(Modifier.padding(start = RailInset, top = 96.bp).width(624.bp), verticalArrangement = Arrangement.spacedBy(18.bp)) {
            Typed(state.text, actions.onMic)
            SText(t("Or hold the mic button on the remote and say a title"), size = 18.bsp, color = SeedyColors.Text3)
            TvKeyboard(keyboard, actions.onEdit, Modifier.padding(top = 8.bp), rightOut = rightOut)
        }
        if (nothing) {
            NothingFound(state, onSeerr = { askSeerr(); seerrList = true }, onClear = { search("") }, first = firstButton, modifier = beside)
        } else {
            Column(
                beside.verticalScroll(rememberScrollState()).padding(bottom = 96.bp),
                verticalArrangement = Arrangement.spacedBy(22.bp),
            ) {
                when {
                    state.idle -> Idle(state, search)
                    state.error -> SText(t("Search didn't work"), size = 22.bsp, weight = 700, color = SeedyColors.Text2)
                    r == null -> SText(t("Searching…"), size = 22.bsp, weight = 700, color = SeedyColors.Text2)
                    r.isEmpty -> Seerr(state, actions, askSeerr, firstPoster)
                    else -> Results(state, actions, askSeerr, firstPoster)
                }
            }
        }
    }
    LaunchedEffect(asking, state.seerr) {
        if (!asking || state.seerr?.loading == true) return@LaunchedEffect
        // Moved away meanwhile: the remote stays where it is. No titles: back to the keyboard.
        if (waiting && (state.seerr?.items.isNullOrEmpty() || !firstPoster.focusSoon())) keyboard.focus.focusSoon()
        asking = false
    }
    LaunchedEffect(Unit) { keyboard.focus.focusSoon() }
}

/** What's typed, with the caret after it, and the mic. */
@Composable
private fun Typed(text: String, onMic: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
        Row(
            Modifier.weight(1f).height(76.bp).clip(RoundedCornerShape(20.bp)).background(SeedyColors.Row).padding(horizontal = 22.bp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.bp),
        ) {
            SIcon(WebIcons.Search, size = 28.bp, color = SeedyColors.Text2, stroke = 2.2f)
            // Together, so the caret sits right against the last letter (and where the first one goes when it's empty).
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                // A long title keeps its end in sight, next to the caret.
                Box(Modifier.weight(1f, fill = false).clipToBounds().wrapContentWidth(Alignment.End, unbounded = true)) {
                    SText(text, size = 30.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                }
                Box(Modifier.padding(start = 1.bp).size(3.bp, 34.bp).clip(RoundedCornerShape(2.bp)).background(LocalAccent.current))
            }
        }
        TvPressable(onMic) { focused ->
            Box(
                Modifier.focusScale(focused, 1.08f).focusRing(focused, radius = 20.bp, gap = 4.bp, ring = 4.bp).size(76.bp).clip(RoundedCornerShape(20.bp))
                    .background(if (focused) SeedyColors.Inverse else Color.White.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center,
            ) {
                SIcon(AppIcons.Mic, size = 30.bp, color = if (focused) SeedyColors.InkInverse else SeedyColors.White)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Idle(state: SearchViewModel.State, onSearch: (String) -> Unit) {
    SText(t("Type a title, a person or a genre"), size = 22.bsp, weight = 700, color = SeedyColors.Text2)
    if (state.recent.isNotEmpty()) {
        SText(t("Recent searches"), size = 22.bsp, weight = 800, color = SeedyColors.White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.bp), verticalArrangement = Arrangement.spacedBy(10.bp)) {
            for (q in state.recent) TvTab(q, false, { onSearch(q) })
        }
    }
    if (state.genres.isNotEmpty()) {
        SText(t("Browse by genre"), Modifier.padding(top = 8.bp), size = 22.bsp, weight = 800, color = SeedyColors.White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.bp), verticalArrangement = Arrangement.spacedBy(10.bp)) {
            for (g in state.genres) TvTab(g, false, { onSearch(g) })
        }
    }
}

@Composable
private fun Results(state: SearchViewModel.State, actions: TvSearchActions, onSeerr: () -> Unit, firstPoster: FocusRequester) {
    val r = state.results ?: return
    SText(t("Results for “{q}”", "q" to state.query), size = 22.bsp, weight = 700, color = SeedyColors.Text2)
    val best = r.best
    val side = remember(r) { (r.titles + r.people).filter { it != best }.sortedByDescending { it.score }.take(3) }
    Row(horizontalArrangement = Arrangement.spacedBy(32.bp)) {
        // 16:9, or as tall as the three results next to it.
        if (best != null) TopHit(best, state.top, actions, Modifier.size(500.bp, maxOf(281.25.bp, (108 * side.size - 18).bp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.bp)) {
            for (h in side) SideRow(h, state, actions)
        }
    }
    val more = remember(r) { r.episodes.filter { it != best } + r.channels }
    if (more.isNotEmpty()) {
        SText(t("Episodes and channels"), Modifier.padding(top = 8.bp), size = 22.bsp, weight = 800, color = SeedyColors.White)
        LazyRow(
            Modifier.fillMaxWidth().ringRoom(10.bp), contentPadding = PaddingValues(10.bp),
            horizontalArrangement = Arrangement.spacedBy(32.bp),
        ) {
            items(more, key = { it.item.id }) { h -> SmallCard(h, actions) }
        }
    }
    Seerr(state, actions, onSeerr, firstPoster)
}

/** The best match: its backdrop, "TOP HIT", the name with the match in the accent, and what Play would do. */
@Composable
private fun TopHit(hit: Hit, top: SearchViewModel.TopPlay?, actions: TvSearchActions, modifier: Modifier) {
    val viewer = LocalViewer.current
    val item = hit.item
    TvPressable({ actions.onOpen(item) }, modifier.tvQuickHold(item)) { focused ->
        LaunchedEffect(focused) { if (focused) actions.onFocus(item) }
        Box(Modifier.fillMaxSize().focusRing(focused, radius = 22.bp, gap = 4.bp, ring = 5.bp).clip(RoundedCornerShape(22.bp)).background(Color(0xFF1A232E))) {
            // Kept, so the ring coming and going doesn't look the picture up again (as in the rows below).
            val picture = remember(item, viewer.images) { viewer.images?.backdrop(item, 640) }
            if (picture != null) AsyncImage(picture, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to SeedyColors.Bg.copy(alpha = 0.92f))))
            SText(
                t("Top hit"), Modifier.padding(20.bp).clip(RoundedCornerShape(10.bp)).background(SeedyColors.Bg.copy(alpha = 0.8f)).padding(horizontal = 12.bp, vertical = 5.bp),
                size = 16.bsp, weight = 800, tracking = 0.08f, color = SeedyColors.Text, uppercase = true,
            )
            Column(Modifier.align(Alignment.BottomStart).padding(start = 28.bp, end = 28.bp, bottom = 26.bp), verticalArrangement = Arrangement.spacedBy(4.bp)) {
                Marked(item.name.orEmpty(), hit.match, 40.bsp, 900, SeedyColors.White, uppercase = true, lineHeight = 0.95f)
                SText(tvTopMeta(item, top), size = 18.bsp, color = SeedyColors.TextHero, maxLines = 1)
            }
        }
    }
}

/** "Show · Resume S3 · E2 · 34 min left", "Movie · 2021 · 1 h 49 min". */
fun tvTopMeta(item: BaseItemDto, top: SearchViewModel.TopPlay?): String = when (item.type) {
    BaseItemKind.SERIES -> {
        val ep = top?.target?.takeIf { top.resume }
        if (ep != null) join(t("Show"), t("Resume {ep}", "ep" to ep.episodeShort), timeLeft(ep.remainingSeconds)) else join(t("Show"), item.yearRange, item.seasonsLabel)
    }
    else -> sideMeta(item)
}

/** The side list's line: "Movie · 2021 · 1 h 49 min", "Movie · 2019 · not watched", "Show · 2024–2026 · 3 seasons". */
fun sideMeta(item: BaseItemDto): String {
    val ud = item.userData
    val run = item.runTimeTicks?.let { duration(ticksToSeconds(it)) }
    return when (item.type) {
        BaseItemKind.SERIES -> join(t("Show"), item.yearRange, item.seasonsLabel)
        BaseItemKind.BOX_SET, BaseItemKind.EPISODE, BaseItemKind.TV_CHANNEL -> rowMeta(item)
        else -> join(
            t("Movie"), item.productionYear,
            when {
                ud != null && ud.playbackPositionTicks > 0 && !ud.played -> timeLeft(item.remainingSeconds)
                ud != null && !ud.played -> t("not watched")
                else -> run
            },
        )
    }
}

@Composable
private fun SideRow(hit: Hit, state: SearchViewModel.State, actions: TvSearchActions) {
    val viewer = LocalViewer.current
    val item = hit.item
    TvPressable({ actions.onOpen(item) }, if (hit.kind == HitKind.Person || hit.kind == HitKind.Channel) Modifier else Modifier.tvQuickHold(item)) { focused ->
        LaunchedEffect(focused) { if (focused && hit.kind != HitKind.Person) actions.onFocus(item) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.bp)) {
            val person = hit.kind == HitKind.Person
            Box(
                Modifier.size(if (person) 90.bp else 160.bp, 90.bp).focusRing(focused, radius = if (person) 45.bp else 14.bp, gap = 4.bp, ring = 4.bp)
                    .clip(if (person) CircleShape else RoundedCornerShape(14.bp)).background(if (person) Color(0xFF3D2436) else Color(0xFF2F2840)),
                contentAlignment = Alignment.Center,
            ) {
                SText(nameInitials(item.name.orEmpty()), size = 26.bsp, weight = 900, color = if (person) Color(0xFFFFB3E6) else Color(0xFFE3C4FF))
                val url = remember(item, viewer.images, viewer.episodeImages) { if (person) viewer.images?.primary(item, 200) else viewer.images?.landscape(item, 320, viewer.episodeImages) }
                if (url != null) AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.bp)) {
                Marked(item.name.orEmpty(), hit.match, 21.bsp, 700, SeedyColors.White)
                SText(if (person) state.personLines[item.id].orEmpty().ifEmpty { " " } else sideMeta(item), size = 17.bsp, color = SeedyColors.Text3, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SmallCard(hit: Hit, actions: TvSearchActions) {
    val viewer = LocalViewer.current
    val item = hit.item
    val channel = hit.kind == HitKind.Channel
    TvPressable({ actions.onOpen(item) }, Modifier.width(280.bp).then(if (channel) Modifier else Modifier.tvQuickHold(item))) { focused ->
        LaunchedEffect(focused) { if (focused) actions.onFocus(item) }
        Column(verticalArrangement = Arrangement.spacedBy(10.bp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).focusRing(focused, radius = 18.bp, gap = 4.bp, ring = 4.bp).clip(RoundedCornerShape(18.bp)).background(if (channel) Color(0xFF2F4A7A) else Color(0xFF1F3A3C))) {
                val url = if (channel) viewer.images?.primary(item, 320) else viewer.images?.landscape(item, 480, viewer.episodeImages)
                Artwork(url, Modifier.matchParentSize(), placeholder = Color.Transparent, scale = if (channel) ContentScale.Fit else ContentScale.Crop)
                if (channel) {
                    SText(
                        t("LIVE"), Modifier.padding(12.bp).clip(RoundedCornerShape(8.bp)).background(Color(0xFFD63C3C)).padding(horizontal = 10.bp, vertical = 4.bp),
                        size = 16.bsp, weight = 800, tracking = 0.06f, color = SeedyColors.White,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.bp)) {
                val lead = if (item.type == BaseItemKind.EPISODE && item.seriesName != null) "${item.seriesName} · " else ""
                Marked(item.name.orEmpty(), hit.match, 19.bsp, 700, SeedyColors.White, lead = lead)
                SText(rowMeta(item), size = 16.bsp, color = SeedyColors.Text3, maxLines = 1)
            }
        }
    }
}

/**
 * Board "Android TV · Search, nothing found": Medu, lost, sweeps the empty results with a torch; ask Seerr for it or
 * clear the search.
 */
@Composable
private fun NothingFound(state: SearchViewModel.State, onSeerr: () -> Unit, onClear: () -> Unit, first: FocusRequester, modifier: Modifier) {
    Box(modifier.padding(bottom = 96.bp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Medu(MeduMood.Search, 250.bp, height = 330.bp)
            SText(
                t("Not on Seedy yet"), Modifier.padding(top = 14.bp),
                size = 54.bsp, weight = 900, lineHeight = 1.08f, tracking = -.015f, color = SeedyColors.White, align = TextAlign.Center,
            )
            SText(
                if (state.seerrOn) t("Medu searched every library for “{q}”. Want to ask for it?", "q" to state.query)
                else t("Medu searched every library for “{q}”. Check the spelling, or try a shorter part of the title.", "q" to state.query),
                Modifier.padding(top = 14.bp).widthIn(max = 760.bp),
                size = 26.bsp, lineHeight = 1.55f, color = Color(0xFFB4B4B4), align = TextAlign.Center,
            )
            Row(Modifier.padding(top = 36.bp), horizontalArrangement = Arrangement.spacedBy(20.bp)) {
                if (state.seerrOn) TvBigButton(t("Request it on Seerr"), onSeerr, Modifier.focusRequester(first), icon = AppIcons.Requests, iconSize = 28.bp, primary = true)
                TvBigButton(t("Clear search"), onClear, if (state.seerrOn) Modifier else Modifier.focusRequester(first))
            }
        }
    }
}

/** "Not here? Find it on Seerr", then Seerr's titles once asked (straight away when the library has nothing). */
@Composable
private fun Seerr(state: SearchViewModel.State, actions: TvSearchActions, onAsk: () -> Unit, firstPoster: FocusRequester) {
    if (!state.seerrOn) return
    val s = state.seerr
    if (s == null) {
        TvPressable(onAsk, Modifier.padding(top = 16.bp)) { focused ->
            Row(
                Modifier.fillMaxWidth().focusRing(focused, radius = 22.bp, gap = 4.bp, ring = 5.bp).clip(RoundedCornerShape(22.bp))
                    .background(if (focused) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.07f)).padding(horizontal = 28.bp, vertical = 22.bp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.bp),
            ) {
                Box(Modifier.size(60.bp).clip(RoundedCornerShape(16.bp)).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                    SIcon(WebIcons.Request, size = 30.bp, color = LocalAccent.current, stroke = 2.2f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.bp)) {
                    SText(t("Not here? Find “{q}” on Seerr", "q" to state.query), size = 22.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                    SText(t("Request movies and shows the server doesn't have"), size = 18.bsp, color = SeedyColors.Text2, maxLines = 1)
                }
            }
        }
        return
    }
    SText(t("Request it"), Modifier.padding(top = 8.bp), size = 22.bsp, weight = 800, color = SeedyColors.White)
    when {
        s.loading -> SText(t("Asking Seerr…"), size = 19.bsp, color = SeedyColors.Text2)
        s.error -> SText(t("Seerr didn't answer, so requests can't be made right now."), size = 19.bsp, color = SeedyColors.Text2)
        s.items.isEmpty() -> SText(t("Seerr doesn’t know “{q}” either. Check the spelling, or try the original title.", "q" to state.query), size = 19.bsp, color = SeedyColors.Text2)
        else -> LazyRow(
            Modifier.fillMaxWidth().ringRoom(10.bp), contentPadding = PaddingValues(10.bp),
            horizontalArrangement = Arrangement.spacedBy(24.bp),
        ) {
            itemsIndexed(s.items, key = { _, it -> "${it.mediaType}:${it.tmdbId}" }) { i, item ->
                Poster(item, if (i == 0) Modifier.focusRequester(firstPoster) else Modifier) { actions.onSeerrTitle(item) }
            }
        }
    }
}

/** A Seerr title: the 2:3 poster with its type, the name and year. */
@Composable
private fun Poster(item: SeerrItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TvPressable(onClick, modifier.width(196.bp)) { focused ->
        Column(verticalArrangement = Arrangement.spacedBy(10.bp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).focusRing(focused, radius = 16.bp, gap = 4.bp, ring = 5.bp).clip(RoundedCornerShape(16.bp))) {
                Artwork(tmdbImage(item.posterPath, "w342"), Modifier.matchParentSize())
                val tv = item.mediaType == "tv"
                SText(
                    if (tv) t("Series") else t("Movie"),
                    Modifier.padding(10.bp).clip(CircleShape).background(if (tv) SeedyColors.TypeSeries else SeedyColors.TypeMovie).padding(horizontal = 11.bp, vertical = 4.bp),
                    size = 13.bsp, weight = 800, tracking = 0.1f, color = SeedyColors.White, uppercase = true,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.bp)) {
                SText(item.title, size = 18.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                SText(join(item.year, starRating(item.rating)), size = 16.bsp, color = SeedyColors.Text3, maxLines = 1)
            }
        }
    }
}

/** [text] with the parts matching [query] in the accent; [lineHeight] below Noto's own trims the box the CSS way. */
@Composable
private fun Marked(text: String, query: String, size: TextUnit, weight: Int, color: Color, uppercase: Boolean = false, lineHeight: Float? = null, lead: String = "") {
    val accent = LocalAccent.current
    val shown: AnnotatedString = remember(text, query, uppercase, lead, accent) {
        buildAnnotatedString {
            append(if (uppercase) lead.uppercase() else lead)
            for ((part, hit) in marks(text, query)) {
                val p = if (uppercase) part.uppercase() else part
                if (hit) withStyle(SpanStyle(color = accent)) { append(p) } else append(p)
            }
        }
    }
    val trim = lineHeight?.takeIf { it < NotoLineRatio }
    BasicText(
        shown,
        if (trim != null) Modifier.cssLineBox(size, trim) else Modifier,
        style = BaseText.copy(fontSize = size, fontWeight = FontWeight(weight), color = color),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
