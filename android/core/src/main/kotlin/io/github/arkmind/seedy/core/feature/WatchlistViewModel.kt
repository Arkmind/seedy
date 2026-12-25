package io.github.arkmind.seedy.core.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.browse.ItemMarks
import io.github.arkmind.seedy.core.watchlist.Watchlist
import io.github.arkmind.seedy.core.watchlist.WatchlistEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.api.BaseItemKind

/**
 * The Watchlist (phone tab and TV place): what the person saved to watch later, newest first, grouped as on the web:
 * movies, shows, and titles from Requests that aren't on the server yet.
 */
class WatchlistViewModel(private val session: UserSession) : ViewModel() {
    /** A group's label is English, for t(). */
    enum class Group(val label: String) {
        Movies("Movies"),
        Shows("Shows"),
        Coming("Not on the server yet"),
    }

    data class State(
        val loading: Boolean = true,
        val failed: Boolean = false,
        val entries: List<WatchlistEntry> = emptyList(),
        /** Null: every group. */
        val only: Group? = null,
        /** Library titles taken off the list since it loaded (a card's menu, a details page), as the list's keys. */
        val removed: Set<String> = emptySet(),
    ) {
        val present: List<Pair<Group, List<WatchlistEntry>>>
            get() = Group.entries.mapNotNull { g ->
                entries.filter { groupOf(it) == g && (it.item == null || Watchlist.key(it.item.id) !in removed) }.takeIf { it.isNotEmpty() }?.let { g to it }
            }
        val shown: List<Pair<Group, List<WatchlistEntry>>> get() = present.filter { only == null || it.first == only }.ifEmpty { present }
        /** How many titles the page lists. */
        val total: Int get() = present.sumOf { it.second.size }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        load()
        val list = session.watchlist
        if (list != null) viewModelScope.launch {
            // Titles taken off the list leave the page at once; one put back (or added elsewhere) comes back.
            var before: Set<String>? = null
            list.keys.collect { k ->
                val prev = before
                before = k.items
                if (prev != null) _state.update { s -> s.copy(removed = s.removed + (prev - k.items) - k.items) }
            }
        }
        viewModelScope.launch {
            session.marks.changes.collect { c ->
                _state.update { s -> s.copy(entries = s.entries.map { e -> if (e.item?.id == c.item.id) e.copy(item = e.item.copy(userData = c.item.userData)) else e }) }
                // The server takes watched movies and finished shows off the list.
                if (c.saved && c.kind == ItemMarks.Kind.Played && _state.value.entries.any { it.item?.id == c.item.id || it.item?.id == c.item.seriesId }) load()
            }
        }
    }

    fun load() {
        val list = session.watchlist ?: return _state.update { it.copy(loading = false) }
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) { runCatching { list.list() }.getOrNull() }
            _state.update { if (entries == null) it.copy(loading = false, failed = it.entries.isEmpty()) else it.copy(loading = false, failed = false, entries = entries) }
            list.load()
        }
    }

    fun show(group: Group?) = _state.update { it.copy(only = group) }

    private val visits = PageVisits()

    /** The tab or place is back on screen: titles may have been added, watched or removed elsewhere. The first call
     *  (opening) does nothing. */
    fun refresh() {
        if (visits.loadAgain()) load()
    }

    companion object {
        fun groupOf(e: WatchlistEntry): Group = when {
            e.item == null -> Group.Coming
            e.item.type == BaseItemKind.SERIES -> Group.Shows
            else -> Group.Movies
        }
    }
}
