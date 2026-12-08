package io.github.arkmind.seedy.core.offline

import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.watchlist.WatchlistApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.UpdateUserItemDataDto
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * Back online: tells the server where the person stopped the titles they watched offline (unless they watched further
 * somewhere else since) and the favorites and watchlist changes made offline, then refreshes what's saved here with
 * the server's watched marks and progress.
 */
object OfflineSync {
    /** What one sync sent: titles marked watched, titles whose place was kept, favorite and watchlist changes. */
    data class Summary(val watched: List<String> = emptyList(), val places: List<String> = emptyList(), val favorites: Int = 0, val watchlist: Int = 0) {
        val empty: Boolean get() = watched.isEmpty() && places.isEmpty() && favorites == 0 && watchlist == 0
    }

    /** The last sync that sent something, for "Back online, all synced" (cleared once shown). */
    private val _sent = MutableStateFlow<Summary?>(null)
    val sent: StateFlow<Summary?> = _sent.asStateFlow()

    fun shown() {
        _sent.value = null
    }

    suspend fun run(session: UserSession, index: OfflineIndex): Summary = withContext(Dispatchers.IO) {
        index.load()
        val key = keyOf(session)
        val api = session.api
        val names = index.list(key).associate { it.itemId to it.item.name.orEmpty() }
        val pushed = mutableSetOf<String>()
        val watched = mutableListOf<String>()
        val places = mutableListOf<String>()
        for ((id, p) in index.progress.value[key].orEmpty().filterValues { !it.synced }) {
            val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: continue
            val ok = runCatching {
                val server = api.userDataApi.getItemUserData(uuid, session.userId).content
                val serverAt = server.lastPlayedDate?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0
                if (serverAt < p.at) {
                    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(p.at), ZoneId.systemDefault())
                    if (p.played) {
                        api.userDataApi.markPlayedItem(uuid, session.userId, at)
                        names[id]?.let(watched::add)
                    } else {
                        api.userDataApi.updateItemUserData(uuid, session.userId, UpdateUserItemDataDto(playbackPositionTicks = p.positionTicks, played = false, lastPlayedDate = at))
                        names[id]?.let(places::add)
                    }
                }
            }.isSuccess
            if (ok) pushed += id
        }
        index.markSynced(key, pushed)

        // Favorites and watchlist changes made offline.
        val done = mutableListOf<OfflineAction>()
        var favorites = 0
        var lists = 0
        val watchlist = if (session.seedy?.watchlist == true) WatchlistApi(api) else null
        for (a in index.actions.value[key].orEmpty()) {
            val uuid = runCatching { UUID.fromString(a.itemId) }.getOrNull()
            if (uuid == null) {
                done += a
                continue
            }
            val ok = runCatching {
                when (a.kind) {
                    "favorite" -> {
                        if (a.on) api.userDataApi.markFavoriteItem(uuid, session.userId) else api.userDataApi.unmarkFavoriteItem(uuid, session.userId)
                        favorites++
                    }
                    "watchlist" -> if (watchlist != null) {
                        if (a.on) watchlist.add(uuid) else watchlist.remove(uuid)
                        lists++
                    }
                }
            }.isSuccess
            if (ok) done += a
        }
        index.clearActions(key, done)

        val entries = index.list(key)
        if (entries.isNotEmpty()) {
            val fresh = runCatching {
                entries.map { it.id }.chunked(100).flatMap { ids ->
                    api.libraryApi.getItems(userId = session.userId, ids = ids, enableUserData = true).content.items
                }
            }.getOrNull()
            if (fresh != null) {
                val byId = fresh.associateBy { it.id.toString() }
                index.update(key) { list -> list.map { e -> byId[e.itemId]?.userData?.let { e.copy(item = e.item.copy(userData = it)) } ?: e } }
                // What was synced is in the titles now.
                index.forgetProgress(key, index.progress.value[key].orEmpty().filterValues { it.synced }.keys)
            }
            val keys = watchlist?.let { w -> runCatching { w.keys().itemIds }.getOrNull() }
            runCatching { index.saveProfile(key, session.user, session.seedy, watchlist = keys, lastSync = System.currentTimeMillis()) }
        }
        val summary = Summary(watched, places, favorites, lists)
        if (!summary.empty) _sent.value = summary
        summary
    }

    fun keyOf(session: UserSession) = OfflineIndex.Key(session.server.id, session.account.userId)
}
