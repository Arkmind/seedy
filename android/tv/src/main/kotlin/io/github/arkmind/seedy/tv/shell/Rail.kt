package io.github.arkmind.seedy.tv.shell

import androidx.compose.foundation.focusable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.animatedWidth
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.ui.components.ProfileSquare
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors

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
    var open by remember { mutableStateOf(false) }
    val currentRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Choosing a place moves the remote into it.
    val choose = { place: TvPlace ->
        onPlace(place)
        if (place == current || landing?.take() != true) focusManager.moveFocus(FocusDirection.Right)
    }
    val width = animateDpAsState(if (open) 380.bp else 112.bp, label = "rail")
    Box(modifier.fillMaxSize()) {
        if (open) Box(Modifier.fillMaxSize().background(Color(0x9E050505)))
        Column(
            Modifier.fillMaxHeight().animatedWidth { width.value }
                .then(if (open) Modifier.shadow(30.bp).background(Color(0xFF121212)) else Modifier)
                .onFocusChanged { open = it.hasFocus }
                .focusProperties { onEnter = { currentRequester.requestFocus() } }
                .focusGroup()
                .padding(vertical = 54.bp, horizontal = if (open) 28.bp else 0.bp),
            horizontalAlignment = if (open) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.bp),
        ) {
            ProfileButton(open, onProfile)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (open) 8.bp else 10.bp, Alignment.CenterVertically)) {
                for (place in places) {
                    RailItem(
                        icon = place.icon, label = t(place.label), open = open, current = place == current,
                        modifier = if (place == current) Modifier.focusRequester(currentRequester) else Modifier,
                        onClick = { choose(place) }, onRest = { onRest(place) },
                    )
                }
            }
            for (place in quiet) {
                RailItem(
                    icon = place.icon, label = t(place.label), open = open, current = place == current, quiet = true,
                    modifier = if (place == current) Modifier.focusRequester(currentRequester) else Modifier,
                    onClick = { choose(place) }, onRest = { onRest(place) },
                )
            }
            RailItem(
                WebIcons.Sliders, t("Settings"), open, current = settingsCurrent, onClick = onSettings, quiet = true,
                modifier = if (settingsCurrent) Modifier.focusRequester(currentRequester) else Modifier,
            )
        }
    }
}

/** Passing over a place takes less. */
private const val RestMs = 150L

@Composable
private fun ProfileButton(open: Boolean, onClick: () -> Unit) {
    val viewer = LocalViewer.current
    TvPressable(onClick) { focused ->
        Row(
            Modifier.focusRing(focused, radius = 18.bp, gap = 4.bp, ring = 4.bp, gapColor = Color(0xFF121212))
                .clip(RoundedCornerShape(18.bp)).padding(horizontal = if (open) 12.bp else 0.bp, vertical = if (open) 8.bp else 0.bp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.bp),
        ) {
            ProfileSquare(viewer.name, viewer.imageUrl, 0, size = 52.bp, radius = 26.bp, letterSize = 22.bsp)
            if (open) {
                Column(verticalArrangement = Arrangement.spacedBy(2.bp)) {
                    SText(viewer.name, size = 20.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                    SText(t("Switch profile"), size = 15.bsp, color = SeedyColors.Text3, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RailItem(
    icon: IconDef,
    label: String,
    open: Boolean,
    current: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    quiet: Boolean = false,
    onRest: () -> Unit = {},
) {
    TvPressable(onClick, modifier) { focused ->
        LaunchedEffect(focused) {
            if (!focused) return@LaunchedEffect
            delay(RestMs)
            onRest()
        }
        val ink = when {
            focused && open -> SeedyColors.InkInverse
            current -> SeedyColors.White
            open && !quiet -> SeedyColors.TextHero
            open -> SeedyColors.TextHero
            else -> SeedyColors.Text3
        }
        val bg = when {
            focused && open -> SeedyColors.Inverse
            focused -> Color.White.copy(alpha = 0.24f)
            // As in Settings' list of sections.
            current -> Color.White.copy(alpha = 0.12f)
            else -> Color.Transparent
        }
        if (open) {
            Row(
                Modifier.fillMaxWidth().height(64.bp)
                    .focusRing(focused, radius = 18.bp, gap = 4.bp, ring = 4.bp, gapColor = Color(0xFF121212))
                    .clip(RoundedCornerShape(18.bp)).background(bg).padding(horizontal = 20.bp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.bp),
            ) {
                SIcon(icon, size = 28.bp, color = ink)
                SText(label, Modifier.weight(1f), size = 21.bsp, weight = if (focused || current) 800 else 600, color = ink, maxLines = 1)
            }
        } else {
            Box(Modifier.size(60.bp).clip(RoundedCornerShape(18.bp)).background(bg), contentAlignment = Alignment.Center) {
                SIcon(icon, size = 28.bp, color = ink)
            }
        }
    }
}
