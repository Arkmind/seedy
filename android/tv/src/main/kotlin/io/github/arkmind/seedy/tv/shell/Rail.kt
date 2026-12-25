package io.github.arkmind.seedy.tv.shell

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrain
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.ui.components.ProfileSquare
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * The TV's places, in the rail's order. Requests only when the server's Seedy is connected to Seerr; Watchlist when
 * it keeps watchlists, Favorites then moving down to the quiet end by Settings ([tvQuietPlaces]).
 */
enum class TvPlace(val label: String, val icon: IconDef) {
    Search("Search", AppIcons.RailSearch),
    Home("Home", WebIcons.Home),
    Movies("Movies", AppIcons.Movies),
    Shows("Shows", AppIcons.Shows),
    LiveTv("Live TV", AppIcons.LiveTv),
    Watchlist("Watchlist", WebIcons.Bookmark),
    Favorites("Favorites", WebIcons.Heart),
    Requests("Requests", AppIcons.Requests),
    /** What's saved on this TV: a quiet place once there's something, and offline's second place. */
    Downloads("Downloads", WebIcons.Download),
}

/** The rail's places: Requests only when Seerr is set up for this person; Watchlist in Favorites' spot when the server keeps them. */
fun tvPlaces(watchlist: Boolean, requests: Boolean): List<TvPlace> = TvPlace.entries.filter {
    when (it) {
        TvPlace.Watchlist -> watchlist
        TvPlace.Favorites -> !watchlist
        TvPlace.Requests -> requests
        TvPlace.Downloads -> false
        else -> true
    }
}

/** The places drawn quietly above Settings: Favorites, once the Watchlist has its spot; Downloads once something is saved. */
fun tvQuietPlaces(watchlist: Boolean, downloads: Boolean = false): List<TvPlace> =
    listOfNotNull(TvPlace.Favorites.takeIf { watchlist }, TvPlace.Downloads.takeIf { downloads })


/**
 * Where the remote waits while a place opens, its titles still on their way: off the rail, which closes at once. Nothing
 * else finds it; the page takes the remote from here as soon as it has something to focus.
 */
@Stable
class TvLanding {
    internal val spot = FocusRequester()
    internal var open by mutableStateOf(false)

    /** Moves the remote here; false when it couldn't. */
    internal fun take(): Boolean {
        open = true
        return runCatching { spot.requestFocus() }.getOrDefault(false).also { if (!it) open = false }
    }
}

/** [landing]'s place on the page: beside the rail, so Left still opens it. */
@Composable
fun TvLandingSpot(landing: TvLanding) {
    Box(
        Modifier.padding(start = RailInset, top = 400.bp).size(1.bp)
            .onFocusChanged { if (!it.isFocused) landing.open = false }
            .focusRequester(landing.spot).focusProperties { canFocus = landing.open }.focusable(),
    )
}

/** How far the page starts from the left edge, past the collapsed rail (boards: 176 px). */
val RailInset = 176.bp

/**
 * Boards "Android TV · Home" and "· Menu open": a 112 px rail of icons that opens into a 380 px labelled menu over a
 * dimmed page while the remote is on it. Moving right leaves it.
 *
 * Opening it lays the menu out once, as wide as it gets, and uncovers it: the frames of that only move the edge of one
 * layer. The entries keep their place in the composition; what the remote changes on them is only drawn again.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvRail(
    places: List<TvPlace>,
    current: TvPlace?,
    onPlace: (TvPlace) -> Unit,
    onProfile: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** Settings is the page on screen (it lights instead of a place). */
    settingsCurrent: Boolean = false,
    /** Places drawn quietly above Settings ([tvQuietPlaces]). */
    quiet: List<TvPlace> = emptyList(),
    /** Where the remote goes when another place is chosen (null: straight into the page beside the rail). */
    landing: TvLanding? = null,
    /** The remote stays on a place a moment: it may be the next one opened. */
    onRest: (TvPlace) -> Unit = {},
) {
    val opened = remember { mutableStateOf(false) }
    val open by opened
    // Read while laying out and drawing: the entries aren't composed again as the menu opens.
    val isOpen = remember { { opened.value } }
    val currentRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Choosing a place moves the remote into it.
    val choose = { place: TvPlace ->
        onPlace(place)
        if (place == current || landing?.take() != true) focusManager.moveFocus(FocusDirection.Right)
    }
    val width = animateDpAsState(if (open) MenuWidth else RailWidth, label = "rail")
    // The place under the remote, once it stays there.
    var under by remember { mutableStateOf<TvPlace?>(null) }
    val rest by rememberUpdatedState(onRest)
    LaunchedEffect(Unit) {
        snapshotFlow { under }.collectLatest { place ->
            if (place == null) return@collectLatest
            delay(RestMs)
            rest(place)
        }
    }
    val words = rememberTextMeasurer(cacheSize = 40)
    WarmWords(words, places + quiet)
    Box(modifier.fillMaxSize()) {
        if (open) Box(Modifier.fillMaxSize().background(Color(0x9E050505)))
        Column(
            Modifier.fillMaxHeight().width(if (open) MenuWidth else RailWidth)
                .graphicsLayer {
                    if (!opened.value) return@graphicsLayer
                    shadowElevation = 30.bp.toPx()
                    shape = Uncovered(width.value.toPx())
                    clip = true
                }
                .drawBehind { if (opened.value) drawRect(MenuGround) }
                .onFocusChanged {
                    opened.value = it.hasFocus
                    if (!it.hasFocus) under = null
                }
                .focusProperties { onEnter = { currentRequester.requestFocus() } }
                .focusGroup()
                .padding(vertical = 54.bp, horizontal = if (open) MenuSide else 0.bp),
            horizontalAlignment = if (open) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.bp),
        ) {
            ProfileButton(isOpen, words, onProfile)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (open) 8.bp else 10.bp, Alignment.CenterVertically)) {
                for (place in places) {
                    RailItem(
                        icon = place.icon, label = t(place.label), open = isOpen, words = words, current = place == current,
                        modifier = if (place == current) Modifier.focusRequester(currentRequester) else Modifier,
                        onClick = { choose(place) }, onFocus = { under = place },
                    )
                }
            }
            for (place in quiet) {
                RailItem(
                    icon = place.icon, label = t(place.label), open = isOpen, words = words, current = place == current,
                    modifier = if (place == current) Modifier.focusRequester(currentRequester) else Modifier,
                    onClick = { choose(place) }, onFocus = { under = place },
                )
            }
            RailItem(
                WebIcons.Sliders, t("Settings"), isOpen, words, current = settingsCurrent, onClick = onSettings,
                modifier = if (settingsCurrent) Modifier.focusRequester(currentRequester) else Modifier,
                onFocus = { under = null },
            )
        }
    }
}

/** Passing over a place takes less. */
private const val RestMs = 150L

private val RailWidth = 112.bp
private val MenuWidth = 380.bp
private val MenuSide = 28.bp
private val MenuGround = Color(0xFF121212)

/** The menu up to [width] px: what's uncovered of it so far. */
private class Uncovered(private val width: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, 0f, width.coerceAtMost(size.width), size.height))
}

private fun wordStyle(size: TextUnit, weight: Int) = BaseText.copy(fontSize = size, fontWeight = FontWeight(weight))

private val EntryBold = wordStyle(21.bsp, 800)
private val EntryPlain = wordStyle(21.bsp, 600)
private val NameStyle = wordStyle(20.bsp, 800)
private val SwitchStyle = wordStyle(15.bsp, 400)

/** Where an entry's name starts, past its icon, and the room it has. */
private val EntryWordsStart = 68.bp
private val EntryWordsRoom = 236.bp
private val NameStart = 80.bp
private val NameRoom = 232.bp

/** One line of the menu, laid out once: the measurer keeps it, so drawing the entry again finds it there. */
private fun Density.line(words: TextMeasurer, text: String, style: TextStyle, room: Dp): TextLayoutResult =
    words.measure(text, style, overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = room.roundToPx()))

/** The menu's names, laid out one a frame once the page is there: the first time it opens, it only draws them. */
@Composable
private fun WarmWords(words: TextMeasurer, places: List<TvPlace>) {
    val density = LocalDensity.current
    LaunchedEffect(words, places) {
        delay(1_500)
        for (label in places.map { t(it.label) } + t("Settings")) for (style in listOf(EntryPlain, EntryBold)) {
            withFrameNanos { }
            density.line(words, label, style, EntryWordsRoom)
        }
    }
}

/** The menu's focus as [io.github.arkmind.seedy.tv.parts.focusRing] draws it, on its own ground. */
private fun DrawScope.menuRing() {
    val gap = 4.bp.toPx()
    val ring = 4.bp.toPx()
    val radius = 18.bp.toPx()
    val out = gap + ring
    drawRoundRect(SeedyColors.White, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(radius + out))
    drawRoundRect(MenuGround, Offset(-gap, -gap), Size(size.width + 2 * gap, size.height + 2 * gap), CornerRadius(radius + gap))
}

@Composable
private fun ProfileButton(open: () -> Boolean, words: TextMeasurer, onClick: () -> Unit) {
    val viewer = LocalViewer.current
    val name = viewer.name
    val switch = t("Switch profile")
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.onFocusChanged { focused = it.isFocused }.clickable(interactionSource = null, indication = null, onClick = onClick)
            .semantics { if (open()) set(SemanticsProperties.Text, listOf(AnnotatedString(name), AnnotatedString(switch))) }
            .layout { measurable, room ->
                val square = 52.bp.roundToPx()
                val isOpen = open()
                val w = if (!isOpen) square else NameStart.roundToPx() + 12.bp.roundToPx() +
                    maxOf(line(words, name, NameStyle, NameRoom).size.width, line(words, switch, SwitchStyle, NameRoom).size.width)
                val h = if (isOpen) square + 16.bp.roundToPx() else square
                val size = room.constrain(IntSize(w, h))
                val placeable = measurable.measure(Constraints.fixed(square, square))
                layout(size.width, size.height) { if (isOpen) placeable.place(12.bp.roundToPx(), 8.bp.roundToPx()) else placeable.place(0, 0) }
            }
            .drawBehind {
                if (!open()) return@drawBehind
                if (focused) menuRing()
                val first = line(words, name, NameStyle, NameRoom)
                val second = line(words, switch, SwitchStyle, NameRoom)
                val gap = 2.bp.roundToPx()
                val top = ((size.height - first.size.height - gap - second.size.height) / 2f).roundToInt().toFloat()
                drawText(first, SeedyColors.White, Offset(NameStart.toPx(), top))
                drawText(second, SeedyColors.Text3, Offset(NameStart.toPx(), top + first.size.height + gap))
            },
    ) {
        ProfileSquare(name, viewer.imageUrl, 0, size = 52.bp, radius = 26.bp, letterSize = 22.bsp)
    }
}

/**
 * A place in the rail: its icon in a 60 px square, or a 64 px line of the open menu. [open] and the focus are read where
 * it's laid out and drawn; only its icon, in another colour, is composed again.
 */
@Composable
private fun RailItem(
    icon: IconDef,
    label: String,
    open: () -> Boolean,
    words: TextMeasurer,
    current: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
) {
    val focus = remember { mutableStateOf(false) }
    val ink = {
        when {
            focus.value && open() -> SeedyColors.InkInverse
            current -> SeedyColors.White
            open() -> SeedyColors.TextHero
            else -> SeedyColors.Text3
        }
    }
    Box(
        modifier
            .onFocusChanged {
                focus.value = it.isFocused
                if (it.isFocused) onFocus()
            }
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .semantics { if (open()) text = AnnotatedString(label) }
            .layout { measurable, room ->
                val size = if (open()) IntSize(room.maxWidth, 64.bp.roundToPx()) else IntSize(60.bp.roundToPx(), 60.bp.roundToPx())
                val placeable = measurable.measure(Constraints.fixed(size.width, size.height))
                layout(size.width, size.height) { placeable.place(0, 0) }
            }
            .drawBehind {
                val focused = focus.value
                val round = CornerRadius(18.bp.toPx())
                if (!open()) {
                    if (focused) drawRoundRect(Color.White.copy(alpha = 0.24f), cornerRadius = round)
                    // As in Settings' list of sections.
                    else if (current) drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = round)
                    return@drawBehind
                }
                if (focused) {
                    menuRing()
                    drawRoundRect(SeedyColors.Inverse, cornerRadius = round)
                } else if (current) drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = round)
                val name = line(words, label, if (focused || current) EntryBold else EntryPlain, EntryWordsRoom)
                drawText(name, ink(), Offset(EntryWordsStart.toPx(), ((size.height - name.size.height) / 2f).roundToInt().toFloat()))
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Centred in its square, or 20 px into its line.
        RailIcon(icon, ink, Modifier.offset { IntOffset((if (open()) 20.bp else 16.bp).roundToPx(), 0) })
    }
}

@Composable
private fun RailIcon(icon: IconDef, ink: () -> Color, modifier: Modifier) = SIcon(icon, modifier, size = 28.bp, color = ink())
