package io.github.arkmind.seedy.core.watchlist

import io.github.arkmind.seedy.core.format.parseDay
import io.github.arkmind.seedy.core.seedy.SeerrDetails
import io.github.arkmind.seedy.core.seedy.SeerrItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.delete
import org.jellyfin.sdk.api.client.extensions.get
import org.jellyfin.sdk.api.client.extensions.post
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

/** A watchlist entry: a library title ([item]), or a title from Requests that isn't on the server yet ([title]). */
@Serializable
data class WatchlistEntry(val key: String = "", val addedAt: String? = null, val item: BaseItemDto? = null, val title: SeerrItem? = null)

@Serializable
data class WatchlistList(val items: List<WatchlistEntry> = emptyList())

/** What's on the watchlist: library item ids ("N" form), and every TMDB title as "movie:123" / "tv:123". */
@Serializable
data class WatchlistKeys(val itemIds: List<String> = emptyList(), val titles: List<String> = emptyList())

@Serializable
internal data class WatchlistTitleBody(val title: String, val year: String?, val posterPath: String?)

@Serializable
internal data class WatchlistAdded(val key: String = "")

/** Seedy's /Seedy/Me/Watchlist endpoints. */
class WatchlistApi(private val api: ApiClient) {
    suspend fun list(): List<WatchlistEntry> = api.get<WatchlistList>("/Seedy/Me/Watchlist").content.items
    suspend fun keys(): WatchlistKeys = api.get<WatchlistKeys>("/Seedy/Me/Watchlist/Keys").content
    suspend fun add(id: UUID) {
        api.post<WatchlistAdded>("/Seedy/Me/Watchlist/Items/{id}", mapOf("id" to id))
    }
    suspend fun remove(id: UUID) {
        api.delete<Unit>("/Seedy/Me/Watchlist/Items/{id}", mapOf("id" to id))
    }
    suspend fun addTitle(t: SeerrItem) {
        api.post<WatchlistAdded>(
            "/Seedy/Me/Watchlist/Titles/{type}/{tmdb}", mapOf("type" to t.mediaType, "tmdb" to t.tmdbId),
            requestBody = WatchlistTitleBody(t.title, t.year, t.posterPath),
        )
    }
    suspend fun removeTitle(mediaType: String, tmdbId: Int) {
        api.delete<Unit>("/Seedy/Me/Watchlist/Titles/{type}/{tmdb}", mapOf("type" to mediaType, "tmdb" to tmdbId))
    }
}

/**
 * The person's watchlist as bookmarks see it (details, Seerr title pages, the Watchlist tab): one per session, so every
 * screen shows the same state. Toggles change it at once and go back if the server says no. A movie leaves the list
 * once watched, a show once every episode is: the server does it, and [load] catches up.
 */
class Watchlist(private val api: WatchlistApi) {
    data class Keys(val items: Set<String> = emptySet(), val titles: Set<String> = emptySet()) {
        fun has(item: BaseItemDto): Boolean = items.contains(norm(item.id))
        fun has(title: SeerrItem): Boolean = titles.contains(titleKey(title.mediaType, title.tmdbId)) ||
            title.jellyfinItemId?.let { items.contains(norm(it)) } == true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _keys = MutableStateFlow(Keys())
    val keys: StateFlow<Keys> = _keys.asStateFlow()

    fun load() {
        scope.launch {
            runCatching { api.keys() }.getOrNull()?.let { k -> _keys.value = Keys(k.itemIds.map(::norm).toSet(), k.titles.toSet()) }
        }
    }

    suspend fun list(): List<WatchlistEntry> = api.list()

    fun has(item: BaseItemDto): Boolean = keys.value.has(item)
    fun has(title: SeerrItem): Boolean = keys.value.has(title)

    /** Puts a movie or show on the list, or takes it off ([on] false). */
    fun set(item: BaseItemDto, on: Boolean) {
        val id = norm(item.id)
        val title = item.providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value?.toIntOrNull()
            ?.let { titleKey(if (item.type == BaseItemKind.SERIES) "tv" else "movie", it) }
        patch(id, title, on)
        scope.launch {
            if (runCatching { if (on) api.add(item.id) else api.remove(item.id) }.isFailure) patch(id, title, !on)
        }
    }

    /** The same for a title from Requests; one already on the server goes on as its library item. */
    fun set(title: SeerrItem, on: Boolean) {
        val key = titleKey(title.mediaType, title.tmdbId)
        val id = title.jellyfinItemId?.let(::norm)
        patch(id, key, on)
        scope.launch {
            if (runCatching { if (on) api.addTitle(title) else api.removeTitle(title.mediaType, title.tmdbId) }.isFailure) patch(id, key, !on)
        }
    }

    private fun patch(id: String?, title: String?, on: Boolean) = _keys.update { k ->
        Keys(
            if (id == null) k.items else if (on) k.items + id else k.items - id,
            if (title == null) k.titles else if (on) k.titles + title else k.titles - title,
        )
    }

    companion object {
        /** Only movies and shows go on a watchlist. */
        fun listable(item: BaseItemDto?): Boolean = item?.type == BaseItemKind.MOVIE || item?.type == BaseItemKind.SERIES

        /** What a title's quick menu puts on the list: the movie or show itself, an episode's show; null for the rest. */
        fun target(item: BaseItemDto): BaseItemDto? = when {
            listable(item) -> item
            item.type == BaseItemKind.EPISODE -> item.seriesId?.let { BaseItemDto(id = it, type = BaseItemKind.SERIES, name = item.seriesName) }
            else -> null
        }

        /** A Seerr title page's title, as the watchlist keeps it. */
        fun title(d: SeerrDetails) = SeerrItem(
            d.tmdbId, d.mediaType, d.title, d.year ?: parseDay(d.releaseDate)?.year?.toString(), posterPath = d.posterPath, jellyfinItemId = d.jellyfinItemId,
        )

        private fun titleKey(mediaType: String, tmdbId: Int) = (if (mediaType == "tv") "tv:" else "movie:") + tmdbId

        /** A library title's key in [Keys.items]. */
        fun key(id: UUID) = norm(id)
        private fun norm(id: UUID) = id.toString().replace("-", "")
        private fun norm(id: String) = id.replace("-", "").lowercase()
    }
}
