package io.github.arkmind.seedy.tv.browse

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import io.github.arkmind.seedy.core.format.cardTitle
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.watchlist.Watchlist
import io.github.arkmind.seedy.tv.parts.TvToast
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.Overlay
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalSession
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** A line of the TV's short menu. */
class TvQuickChoice(val icon: IconDef, val label: String, val sub: String? = null, val run: () -> Unit)

/** What a card adds to its menu: Continue watching's own Mark as watched ([watched]) and its lines after the rest ([more]). */
class TvQuickExtras(val watched: (() -> Unit)? = null, val more: List<TvQuickChoice> = emptyList())

/**
 * Hold OK (or press Menu) on any poster (board WatchlistAdd, "On TV, hold OK"): the place keeps one, the cards open
 * it, [TvQuickMenuHost] draws the side menu and gives the remote back to the card after.
 */
@Stable
class TvQuickMenu {
    var item by mutableStateOf<BaseItemDto?>(null)
        private set
    var extras: TvQuickExtras? = null
        private set
    var note by mutableStateOf<String?>(null)
    internal var card: FocusRequester? = null
    /** The card the remote is on, for the page to find it again. */
    internal var under by mutableStateOf<FocusRequester?>(null)
    internal var refocus by mutableStateOf<FocusRequester?>(null)

    fun open(item: BaseItemDto, card: FocusRequester?, extras: TvQuickExtras? = null) {
        this.card = card
        this.extras = extras
        this.item = item
    }

    fun close() {
        item = null
        refocus = card
    }
}

val LocalTvQuickMenu = staticCompositionLocalOf<TvQuickMenu?> { null }

/**
 * Held OK opens the card's menu instead of its page (the click comes on release, so the release is kept from it); the
 * remote's Menu key does too. Nothing changes where the place has no menu.
 */
@Composable
fun Modifier.tvQuickHold(item: BaseItemDto, extras: TvQuickExtras? = null): Modifier {
    val menu = LocalTvQuickMenu.current
    if (menu == null) return this
    val self = remember { FocusRequester() }
    val found = onFocusChanged { if (it.isFocused) menu.under = self else if (menu.under === self) menu.under = null }
    val held = if (item.type == BaseItemKind.PERSON || item.type == BaseItemKind.TV_CHANNEL) found else found.tvHold { menu.open(item, self, extras) }
    return held.focusRequester(self)
}

/** OK held down, or the Menu key: [onMenu]. */
@Composable
fun Modifier.tvHold(onMenu: () -> Unit): Modifier {
    var held by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { e ->
        val center = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        when {
            e.key == Key.Menu && e.type == KeyEventType.KeyUp -> { onMenu(); true }
            center && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 1 -> { held = true; onMenu(); true }
            center && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 1 -> true
            center && e.type == KeyEventType.KeyUp && held -> { held = false; true }
            else -> false
        }
    }
}

/** Draws [menu]'s side menu while one is open and its note (bottom left, [start] from the edge). */
@Composable
fun BoxScope.TvQuickMenuHost(menu: TvQuickMenu, start: Dp) {
    val session = LocalSession.current
    val item = menu.item
    if (item != null && session != null) {
        val keys = session.watchlist?.keys?.collectAsState()
        val choices = tvQuickChoices(item, menu.extras, session, keys?.value, menu)
        Overlay { TvQuickPanel(item, choices, menu::close) }
    }
    TvToast(menu.note, { menu.note = null }, start)
    LaunchedEffect(menu.refocus) {
        val card = menu.refocus ?: return@LaunchedEffect
        card.focusSoon()
        menu.refocus = null
    }
}

/** Board WatchlistAdd's short menu as a side panel: the title over its choices, the bookmark first. */
@Composable
fun TvQuickPanel(item: BaseItemDto, choices: List<TvQuickChoice>, onDismiss: () -> Unit) {
    TvSidePanel(item.cardTitle, onDismiss) { first: FocusRequester ->
        choices(choices, first, onDismiss)
    }
}

@Composable
private fun ColumnScope.choices(choices: List<TvQuickChoice>, first: FocusRequester, onDismiss: () -> Unit) {
    choices.forEachIndexed { i, c ->
        TvChoice(c.label, false, { onDismiss(); c.run() }, if (i == 0) Modifier.focusRequester(first) else Modifier, sub = c.sub, icon = c.icon)
    }
}

private fun tvQuickChoices(item: BaseItemDto, extras: TvQuickExtras?, session: UserSession, keys: Watchlist.Keys?, menu: TvQuickMenu): List<TvQuickChoice> = buildList {
    val list = session.watchlist
    val target = Watchlist.target(item)
    if (list != null && target != null && keys != null) {
        val on = keys.has(target)
        val name = target.name.orEmpty()
        add(
            TvQuickChoice(if (on) AppIcons.BookmarkFilled else WebIcons.Bookmark, if (on) t("Remove from watchlist") else t("Add to watchlist")) {
                list.set(target, !on)
                menu.note = if (on) t("Removed {name} from your watchlist", "name" to name) else t("{name} is on your watchlist", "name" to name)
            },
        )
    }
    if (item.type in TvWatchable) {
        val played = item.userData?.played == true
        val label = when {
            played -> t("Mark as unwatched")
            item.type == BaseItemKind.SERIES -> t("Mark series as watched")
            else -> t("Mark as watched")
        }
        add(
            TvQuickChoice(WebIcons.Check, label) {
                val watched = extras?.watched
                if (watched != null && !played) return@TvQuickChoice watched()
                session.marks.setPlayed(item, !played) { ok ->
                    if (!ok) menu.note = t("Couldn’t update {name}", "name" to item.cardTitle)
                    else if (!played) session.watchlist?.load()
                }
            },
        )
    }
    if (item.type != BaseItemKind.PERSON && item.type != BaseItemKind.TV_CHANNEL) {
        val fav = item.userData?.isFavorite == true
        add(
            TvQuickChoice(if (fav) AppIcons.HeartFilled else WebIcons.Heart, if (fav) t("Remove from favorites") else t("Add to favorites")) {
                session.marks.setFavorite(item, !fav) { ok -> if (!ok) menu.note = t("Couldn’t update {name}", "name" to item.cardTitle) }
            },
        )
    }
    addAll(extras?.more.orEmpty())
}

private val TvWatchable = setOf(
    BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.SEASON, BaseItemKind.EPISODE, BaseItemKind.VIDEO, BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.BOX_SET, BaseItemKind.TRAILER,
)
