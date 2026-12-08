package io.github.arkmind.seedy.core.browse

import io.github.arkmind.seedy.core.format.blankUserData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalDateTime

/**
 * Watched and favorite marks set from a title's quick menu (the phone's long press, the TV's held OK) or its details
 * page. One per session: every screen showing the title (home rows, search, a library, Favorites, the Watchlist)
 * patches its cards from [changes] instead of loading again. A mark shows at once and goes back if the server says no.
 */
class ItemMarks internal constructor(private val browse: () -> Browse) {
    enum class Kind { Played, Favorite }

    /** [item] with its new user data; [saved] once the server took it (or the mark went back). */
    class Change(val item: BaseItemDto, val kind: Kind, val saved: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _changes = MutableSharedFlow<Change>(extraBufferCapacity = 32)
    val changes: SharedFlow<Change> = _changes.asSharedFlow()

    /** A mark set elsewhere (the details page) and saved: the other screens follow. */
    fun saved(item: BaseItemDto, kind: Kind) {
        _changes.tryEmit(Change(item, kind, saved = true))
    }

    /** Marks [item] watched, or not ([on] false); [done] says whether the server took it. */
    fun setPlayed(item: BaseItemDto, on: Boolean, done: (Boolean) -> Unit = {}) =
        set(item, item.withPlayed(on), Kind.Played, { browse().setPlayed(item.id, on) }, done)

    /** Hearts [item], or takes the heart off ([on] false); [done] says whether the server took it. */
    fun setFavorite(item: BaseItemDto, on: Boolean, done: (Boolean) -> Unit = {}) =
        set(item, item.copy(userData = (item.userData ?: blankUserData(item)).copy(isFavorite = on)), Kind.Favorite, { browse().setFavorite(item.id, on) }, done)

    private fun set(item: BaseItemDto, marked: BaseItemDto, kind: Kind, call: suspend () -> Unit, done: (Boolean) -> Unit) {
        _changes.tryEmit(Change(marked, kind, saved = false))
        scope.launch {
            val ok = runCatching { call() }.isSuccess
            _changes.tryEmit(Change(if (ok) marked else item, kind, saved = true))
            done(ok)
        }
    }
}

/** The item with its watched mark set as Jellyfin keeps it: dated, its resume point gone, a show's episodes counted. */
fun BaseItemDto.withPlayed(on: Boolean): BaseItemDto {
    val unplayed = if (on) 0 else if (type == BaseItemKind.SERIES || type == BaseItemKind.SEASON) recursiveItemCount else userData?.unplayedItemCount
    return copy(
        userData = (userData ?: blankUserData(this)).copy(
            played = on, playbackPositionTicks = 0, playedPercentage = 0.0, lastPlayedDate = if (on) LocalDateTime.now() else null, unplayedItemCount = unplayed,
        ),
    )
}

/** This list with [changed]'s user data on its copies of that title (the same list when it isn't there). */
fun List<BaseItemDto>.marked(changed: BaseItemDto): List<BaseItemDto> =
    if (none { it.id == changed.id }) this else map { if (it.id == changed.id) it.copy(userData = changed.userData) else it }

/** Search's hits with [changed]'s user data. */
fun SearchResults.marked(changed: BaseItemDto): SearchResults {
    fun Hit.marked() = if (item.id == changed.id) copy(item = item.copy(userData = changed.userData)) else this
    if (all.none { it.item.id == changed.id }) return this
    return copy(best = best?.marked(), titles = titles.map { it.marked() }, episodes = episodes.map { it.marked() })
}
