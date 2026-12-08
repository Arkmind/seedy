package io.github.arkmind.seedy.mobile.manage

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import io.github.arkmind.seedy.core.format.cardTitle
import io.github.arkmind.seedy.core.format.duration
import io.github.arkmind.seedy.core.format.episodeShort
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.format.libraryMeta
import io.github.arkmind.seedy.core.format.seasonsLabel
import io.github.arkmind.seedy.core.format.ticksToSeconds
import io.github.arkmind.seedy.core.format.yearRange
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.manage.AddTarget
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.watchlist.Watchlist
import io.github.arkmind.seedy.mobile.browse.BottomSheet
import io.github.arkmind.seedy.mobile.parts.Toast
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.ui.components.Artwork
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalSession
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/**
 * What a card adds to its title's quick sheet: Continue watching's own Mark as watched ([watched], which also takes
 * the card out of the row) and its lines after the rest ([more]).
 */
class QuickExtras(val watched: (() -> Unit)? = null, val more: List<MenuEntry> = emptyList())

/** A line of the quick sheet; [lead] is Add to watchlist on top, on the board's light band. */
class QuickEntry(val icon: IconDef, val label: String, val sub: String? = null, val lead: Boolean = false, val stroke: Float = icon.stroke, val run: () -> Unit)

/**
 * A long press on any title card (board WatchlistAdd, "On a phone, long-press"): the page's shell keeps one, the
 * cards open it, and [QuickMenuHost] draws the sheet and its toast.
 */
@Stable
class QuickMenu {
    class Note(val text: String, val icon: IconDef? = null, val undo: (() -> Unit)? = null)

    var item by mutableStateOf<BaseItemDto?>(null)
        private set
    var extras: QuickExtras? = null
        private set
    var note by mutableStateOf<Note?>(null)

    fun open(item: BaseItemDto, extras: QuickExtras? = null) {
        this.extras = extras
        this.item = item
    }

    fun close() {
        item = null
    }

    fun say(text: String, icon: IconDef? = null, undo: (() -> Unit)? = null) {
        note = Note(text, icon, undo)
    }
}

val LocalQuickMenu = staticCompositionLocalOf<QuickMenu?> { null }

/**
 * A card's press: a tap opens it; a long press (with the system's long-press buzz) opens its quick sheet where the
 * page has one, else does nothing more than a tap.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.quickPress(item: BaseItemDto, onClick: () -> Unit, extras: QuickExtras? = null): Modifier = composed {
    val menu = LocalQuickMenu.current
    if (menu == null || item.type == BaseItemKind.PERSON || item.type == BaseItemKind.TV_CHANNEL) {
        tap(onClick = onClick)
    } else {
        val haptics = LocalHapticFeedback.current
        combinedClickable(
            interactionSource = null, indication = null, onClick = onClick,
            onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menu.open(item, extras) },
        )
    }
}

/** Draws [menu]'s sheet while one is open, the playlist sheets it leads to, and its toast (placed by [toast]). */
@Composable
fun QuickMenuHost(menu: QuickMenu, toast: Modifier) {
    val session = LocalSession.current
    val images = LocalViewer.current.images
    val sheets = rememberManageSheets()
    val item = menu.item
    if (item != null && session != null) {
        val keys = session.watchlist?.keys?.collectAsState()
        val entries = quickEntries(item, menu.extras, session, keys?.value, menu) {
            sheets.show("playlist", AddTarget(listOf(item.id.toString()), item.name.orEmpty(), item.type.serialName, images?.poster(item, 120)))
        }
        QuickSheet(item, entries, menu::close)
    }
    ManageSheetHost(sheets, say = { menu.say(it) }, onDeleted = { _, _ -> })
    val note = menu.note
    Toast(note?.text, { menu.note = null }, toast, icon = note?.icon, action = if (note?.undo != null) t("Undo") else null, onAction = { note?.undo?.invoke() })
}

/** The sheet's lines for [item]: watchlist, watched, favorite, a playlist, then the card's own. */
private fun quickEntries(
    item: BaseItemDto,
    extras: QuickExtras?,
    session: UserSession,
    keys: Watchlist.Keys?,
    menu: QuickMenu,
    onPlaylist: () -> Unit,
): List<QuickEntry> = buildList {
    val list = session.watchlist
    val target = Watchlist.target(item)
    if (list != null && target != null && keys != null) {
        val on = keys.has(target)
        val name = target.name.orEmpty()
        add(
            QuickEntry(if (on) AppIcons.BookmarkFilled else WebIcons.Bookmark, if (on) t("Remove from watchlist") else t("Add to watchlist"), lead = true, stroke = 2.1f) {
                list.set(target, !on)
                if (on) menu.say(t("Removed {name} from your watchlist", "name" to name))
                else menu.say(t("{name} is on your watchlist", "name" to name), AppIcons.BookmarkFilled) { list.set(target, false) }
            },
        )
    }
    if (item.type in Watchable) {
        val played = item.userData?.played == true
        val label = when {
            played -> t("Mark as unwatched")
            item.type == BaseItemKind.SERIES -> t("Mark series as watched")
            else -> t("Mark as watched")
        }
        add(
            QuickEntry(WebIcons.Check, label, stroke = 2.4f) {
                val watched = extras?.watched
                if (watched != null && !played) return@QuickEntry watched()
                session.marks.setPlayed(item, !played) { ok ->
                    if (!ok) menu.say(t("Couldn’t update {name}", "name" to item.cardTitle))
                    // The server takes watched movies and finished shows off the watchlist.
                    else if (!played) session.watchlist?.load()
                }
            },
        )
    }
    if (item.type != BaseItemKind.PERSON) {
        val fav = item.userData?.isFavorite == true
        add(
            QuickEntry(if (fav) AppIcons.HeartFilled else WebIcons.Heart, if (fav) t("Remove from favorites") else t("Add to favorites")) {
                session.marks.setFavorite(item, !fav) { ok -> if (!ok) menu.say(t("Couldn’t update {name}", "name" to item.cardTitle)) }
            },
        )
    }
    if (playlistable(item)) {
        add(QuickEntry(WebIcons.PlaylistPlay, t("Add to a playlist"), run = onPlaylist))
    }
    for (e in extras?.more.orEmpty()) add(QuickEntry(e.icon, e.label, e.sub, run = e.run))
}

/** What can be marked watched from the sheet (videos, and what holds them). */
private val Watchable = setOf(
    BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.SEASON, BaseItemKind.EPISODE, BaseItemKind.VIDEO, BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.BOX_SET, BaseItemKind.TRAILER,
)

/**
 * Board WatchlistAdd's quick sheet: the title (its 64 × 36 picture, name and "Movie · 2026 · 1 h 41 min") over short
 * lines, Add to watchlist first on a light band.
 */
@Composable
fun QuickSheet(item: BaseItemDto, entries: List<QuickEntry>, onDismiss: () -> Unit) {
    val viewer = LocalViewer.current
    BottomSheet(onDismiss, color = SeedyColors.Row) {
        val bottom = max(26.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = bottom)) {
            Row(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Artwork(viewer.images?.landscape(item, 160, viewer.episodeImages), Modifier.size(64.dp, 36.dp).clip(RoundedCornerShape(7.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    SText(item.cardTitle, size = 14.sp, weight = 800, color = SeedyColors.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val meta = quickMeta(item)
                    if (meta.isNotEmpty()) SText(meta, size = 12.sp, color = SeedyColors.Text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            for (e in entries) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(11.dp))
                        .background(if (e.lead) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                        .tap { onDismiss(); e.run() }.padding(horizontal = 12.dp, vertical = if (e.sub != null) 7.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SIcon(e.icon, size = 17.dp, color = SeedyColors.Text, stroke = e.stroke)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        SText(e.label, size = 13.sp, weight = if (e.lead) 800 else 600, color = SeedyColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (e.sub != null) SText(e.sub, size = 12.sp, color = SeedyColors.Text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** "Movie · 2026 · 1 h 41 min", "Series · 2024–2026 · 4 seasons", "S3 · E2 · The Pass". */
fun quickMeta(item: BaseItemDto): String = when (item.type) {
    BaseItemKind.MOVIE -> join(t("Movie"), item.yearRange, item.runTimeTicks?.let { duration(ticksToSeconds(it)) })
    BaseItemKind.SERIES -> join(t("Series"), item.yearRange, item.seasonsLabel)
    BaseItemKind.EPISODE -> join(item.episodeShort, item.name)
    BaseItemKind.BOX_SET -> item.libraryMeta
    else -> item.yearRange
}
