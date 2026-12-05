package io.github.arkmind.seedy.core.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.session.UserSession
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
    ) {
        val present: List<Pair<Group, List<WatchlistEntry>>>
            get() = Group.entries.mapNotNull { g -> entries.filter { groupOf(it) == g }.takeIf { it.isNotEmpty() }?.let { g to it } }
        val shown: List<Pair<Group, List<WatchlistEntry>>> get() = present.filter { only == null || it.first == only }.ifEmpty { present }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        load()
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

    private var shown = false

    /** The tab or place is back on screen: titles may have been added, watched or removed elsewhere. The first call
     *  (opening) does nothing. */
    fun refresh() {
        if (shown) load() else shown = true
    }

    companion object {
        fun groupOf(e: WatchlistEntry): Group = when {
            e.item == null -> Group.Coming
            e.item.type == BaseItemKind.SERIES -> Group.Shows
            else -> Group.Movies
        }
    }
}
