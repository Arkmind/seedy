package io.github.arkmind.seedy.core.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.browse.Browse
import io.github.arkmind.seedy.core.browse.ItemMarks
import io.github.arkmind.seedy.core.browse.clearResume
import io.github.arkmind.seedy.core.browse.marked
import io.github.arkmind.seedy.core.home.Home
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.requests.SeerrTitle
import io.github.arkmind.seedy.core.seedy.FeaturedEntry
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.wrapped.WrappedTeaser
import io.github.arkmind.seedy.core.wrapped.wrappedStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.model.api.BaseItemDto

/** Home for both screen sets: the hero's titles and the rows, each filling in as its titles arrive. */
class HomeViewModel(private val session: UserSession) : ViewModel() {
    private val home = Home(session)

    data class Row(
        val row: HomeRow,
        val title: String,
        /** Null while loading. */
        val items: List<BaseItemDto>? = null,
        /** Top 10 only: how many profiles watched each title. */
        val profiles: List<Int> = emptyList(),
        /** Discover and Upcoming movies: Seerr's titles (null while loading). */
        val seerr: List<SeerrTitle>? = null,
    ) {
        val seerrRow: Boolean get() = row.kind in Home.SeerrKinds
        /** Its titles aren't here yet. */
        val loading: Boolean get() = if (seerrRow) seerr == null else items == null
    }

    data class State(
        val loading: Boolean = true,
        val hasHero: Boolean = true,
        val featured: List<FeaturedEntry>? = null,
        val rows: List<Row> = emptyList(),
        val libraries: List<BaseItemDto> = emptyList(),
        /** Pull to refresh is fetching everything again (the rows on screen stay until it's done). */
        val refreshing: Boolean = false,
        /** This year's Seedy Wrapped, offered under the hero while it's December (servers with Seedy). */
        val wrapped: WrappedTeaser? = null,
    ) {
        /** Rows with titles to show (still-loading rows included, empty ones dropped). */
        val visibleRows: List<Row> by lazy(LazyThreadSafetyMode.PUBLICATION) {
            rows.filter { if (it.seerrRow) it.seerr == null || it.seerr.isNotEmpty() else it.items == null || it.items.isNotEmpty() }
        }

        /** How many of [visibleRows], from the top, are in their final place: the first one still loading may turn out empty and go. */
        val placedRows: Int by lazy(LazyThreadSafetyMode.PUBLICATION) { visibleRows.indexOfFirst { it.loading }.let { if (it < 0) visibleRows.size else it } }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** The load or reload under way: a newer one takes its place. */
    private var loading: Job? = null

    init {
        load()
        // A setting that decides the rows was saved: Home follows (the TV has no pull to refresh).
        viewModelScope.launch {
            session.homeSettings.drop(1).collect { reload() }
        }
        // Another language: the headings follow at once, then the titles, which the server sends in it.
        viewModelScope.launch {
            I18n.changes.drop(1).collect {
                if (_state.value.rows.all { it.loading }) return@collect load()
                _state.update { s -> s.copy(rows = s.rows.map { it.copy(title = Home.title(it.row)) }) }
                reload()
            }
        }
        // A title's menu set a mark: the cards follow; a saved watched mark moves Continue watching and Next up on.
        viewModelScope.launch {
            session.marks.changes.collect { c ->
                _state.update { s -> s.copy(rows = s.rows.map { r -> r.items?.marked(c.item)?.takeIf { it !== r.items }?.let { r.copy(items = it) } ?: r }) }
                if (c.saved && c.kind == ItemMarks.Kind.Played) {
                    val libraries = _state.value.libraries
                    for (r in _state.value.rows.filter { it.row.kind == "continue" || it.row.kind == "nextup" }) launch { fill(r.row, libraries) }
                }
            }
        }
    }

    fun load() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val views = async { runCatching { home.libraries() }.getOrDefault(emptyList()) }
            val rows = runCatching { home.rows { views.await() } }.getOrDefault(emptyList())
            val libraries = views.await()
            ensureActive()
            val hasHero = rows.any { it.kind == "featured" }
            val list = rows.filter { it.kind != "featured" }
            _state.update { State(loading = false, hasHero = hasHero, libraries = libraries, rows = list.map { Row(it, Home.title(it)) }) }
            if (hasHero) launch {
                val featured = runCatching { home.featured() }.getOrDefault(emptyList())
                ensureActive()
                _state.update { it.copy(featured = featured) }
            }
            // The rows on screen first, then the others: a server asked for all of them at once answers each one later.
            val onScreen = list.take(OnScreen).map { row -> launch { fill(row, libraries) } }
            withTimeoutOrNull(HeadStartMs) { onScreen.joinAll() }
            for (row in list.drop(OnScreen)) launch { fill(row, libraries) }
            launch { loadWrapped() }
        }
    }

    private companion object {
        /** Rows a TV or a phone shows without scrolling, and how long the ones under them wait for these. */
        const val OnScreen = 3
        const val HeadStartMs = 600L
    }

    private suspend fun loadWrapped() {
        val current = wrappedStatus(session)?.current
        _state.update { it.copy(wrapped = current) }
    }

    /** Pull to refresh: the rows and the hero again, swapped in all at once when they're in. */
    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        reload()
    }

    /** Everything again, swapped in all at once; what's on screen stays until then. */
    private fun reload() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val views = async { runCatching { home.libraries() }.getOrDefault(_state.value.libraries) }
            val rows = runCatching { home.rows { views.await() } }.getOrNull()
            val libraries = views.await()
            ensureActive()
            if (rows == null) {
                _state.update { it.copy(loading = false, refreshing = false) }
                return@launch
            }
            val hasHero = rows.any { it.kind == "featured" }
            val list = rows.filter { it.kind != "featured" }
            val (featured, filled) = coroutineScope {
                val featured = async { if (hasHero) runCatching { home.featured() }.getOrDefault(emptyList()) else null }
                val filled = list.map { r -> async { rowFor(r, libraries) } }
                featured.await() to filled.awaitAll()
            }
            ensureActive()
            _state.update { State(loading = false, hasHero = hasHero, featured = featured, rows = filled, libraries = libraries, wrapped = it.wrapped) }
            loadWrapped()
        }
    }

    /**
     * A Continue watching card's menu: marks the title watched ([watched]), or takes it out of the row without
     * marking it (its resume point goes, so it starts over). The card leaves at once, then Continue watching and Next
     * up fill again. [done] says whether it worked.
     */
    fun finishWatching(item: BaseItemDto, watched: Boolean, done: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) { if (watched) Browse(session).setPlayed(item.id, true) else session.clearResume(item.id) }
            }.isSuccess
            if (ok) {
                _state.update { s -> s.copy(rows = s.rows.map { r -> if (r.row.kind == "continue") r.copy(items = r.items?.filter { it.id != item.id }) else r }) }
                val libraries = _state.value.libraries
                for (r in _state.value.rows.filter { it.row.kind == "continue" || it.row.kind == "nextup" }) launch { fill(r.row, libraries) }
            }
            done(ok)
        }
    }

    private suspend fun fill(row: HomeRow, libraries: List<BaseItemDto>) {
        val filled = rowFor(row, libraries)
        currentCoroutineContext().ensureActive()
        _state.update { s -> s.copy(rows = s.rows.map { if (it.row.id == row.id) filled else it }) }
    }

    /** A row with its titles (empty when they can't be had). */
    private suspend fun rowFor(row: HomeRow, libraries: List<BaseItemDto>): Row =
        if (row.kind == "top10") {
            val entries = runCatching { home.top10() }.getOrDefault(emptyList())
            Row(row, Home.title(row), entries.map { it.item }, entries.map { it.profiles })
        } else if (row.kind in Home.SeerrKinds) {
            Row(row, Home.title(row), seerr = runCatching { home.seerr(row) }.getOrDefault(emptyList()))
        } else {
            Row(row, Home.title(row), runCatching { home.items(row, libraries) }.getOrDefault(emptyList()))
        }
}
