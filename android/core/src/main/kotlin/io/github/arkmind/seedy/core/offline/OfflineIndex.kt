package io.github.arkmind.seedy.core.offline

import android.content.Context
import io.github.arkmind.seedy.core.seedy.SeedyMe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSegmentDto
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.UserDto
import java.io.File
import java.net.URI
import java.util.UUID

/** Where a title kept for offline stands (the download engine keeps it in step). */
@Serializable
enum class OfflineState { Queued, Downloading, Paused, Done, Failed }

/**
 * A text subtitle saved next to the video as WebVTT: Jellyfin's stream index and the file's name. A styled one (ASS,
 * SSA) also keeps its script as it is in [styled], for libass.
 */
@Serializable
data class OfflineSubtitle(val index: Int, val file: String, val styled: String? = null)

/** A font packed in the video (a Matroska attachment), saved for its styled subtitles: its name and the file's. */
@Serializable
data class OfflineFont(val name: String, val file: String)

/**
 * A movie or episode kept on this device for offline viewing: the title as the server described it when it was
 * saved, what the download engine fetches, and what came with it (subtitles, skip segments, artwork).
 */
@Serializable
data class OfflineEntry(
    val itemId: String,
    val item: BaseItemDto,
    /** An episode's show and season, for the offline pages. */
    val series: BaseItemDto? = null,
    val season: BaseItemDto? = null,
    /** The download engine's id ("serverId:userId:itemId"). */
    val downloadId: String = "",
    /** "original", "high" or "saver": what was asked for (Settings · Downloads › Download quality). */
    val quality: String = "original",
    /** The server's conversion (HLS) rather than the file as it is: always below Original, and Original this device can't play. */
    val hls: Boolean = false,
    /** The video as it plays here: the server's file, or what the conversion holds (its picture, one sound track). */
    val source: MediaSourceInfo? = null,
    val audioIndex: Int? = null,
    val subtitles: List<OfflineSubtitle> = emptyList(),
    /** The fonts its styled subtitles draw with (none when it has none). */
    val fonts: List<OfflineFont> = emptyList(),
    val segments: List<MediaSegmentDto> = emptyList(),
    /** Saved pictures: "ownerId:Primary" (an item's id and Jellyfin's image type) → file name in the entry's folder. */
    val art: Map<String, String> = emptyMap(),
    /** Bytes: the file's size, or the conversion's estimate until it's done. */
    val size: Long = 0,
    val state: OfflineState = OfflineState.Queued,
    /** Smart Download chose it (and may take it away); else someone asked for it. */
    val smart: Boolean = false,
    /** Why Smart Download chose it: "next", "watchlist", "new" or "picks". */
    val reason: String? = null,
    val addedAt: Long = 0,
    val doneAt: Long = 0,
) {
    val id: UUID get() = UUID.fromString(itemId)
    val done: Boolean get() = state == OfflineState.Done
    val converted: Boolean get() = hls
    val isEpisode: Boolean get() = item.type == BaseItemKind.EPISODE
    val seriesId: String? get() = item.seriesId?.toString()
}

/** Where someone stopped watching a saved title on this device; [synced] once the server has it. */
@Serializable
data class LocalProgress(val positionTicks: Long, val played: Boolean, val at: Long, val synced: Boolean = false)

/**
 * A show something was saved from: its seasons and each season's episodes (saved or not), for the offline page, with
 * the episodes' pictures ([art]: "ownerId:Primary" → file name in the show's folder) so those not saved still have one.
 */
@Serializable
data class OfflineShow(
    val series: BaseItemDto,
    val seasons: List<BaseItemDto> = emptyList(),
    val episodes: Map<String, List<BaseItemDto>> = emptyMap(),
    val art: Map<String, String> = emptyMap(),
)

/** A change made offline that the server gets once it's back: "favorite" or "watchlist" on [itemId], turned [on]. */
@Serializable
data class OfflineAction(val itemId: String, val kind: String, val on: Boolean, val at: Long, val name: String = "")

/** The profile as it was when it last saved something: Seedy opens it from this without the server. */
@Serializable
data class OfflineProfile(
    val user: UserDto,
    val me: SeedyMe? = null,
    /** Watchlist ids (32-hex), so the offline pages show what's on it. */
    val watchlist: List<String> = emptyList(),
    /** When the server last got what was watched here (epoch ms). */
    val lastSync: Long = 0,
)

/**
 * The titles each profile keeps for offline viewing, on this device: small JSON files per profile in the app's
 * storage (the profile, its entries and shows, where it stopped, changes made offline); subtitles and pictures in
 * each entry's own folder. The videos themselves are the download engine's.
 */
class OfflineIndex(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "offline")
    private val mutex = Mutex()

    /** A profile on a server. */
    data class Key(val serverId: String, val userId: String) {
        fun downloadId(itemId: String) = "$serverId:$userId:$itemId"
    }

    /** Everything kept, per profile; screens follow it. */
    private val _entries = MutableStateFlow<Map<Key, List<OfflineEntry>>>(emptyMap())
    val entries: StateFlow<Map<Key, List<OfflineEntry>>> = _entries.asStateFlow()

    private val _progress = MutableStateFlow<Map<Key, Map<String, LocalProgress>>>(emptyMap())
    val progress: StateFlow<Map<Key, Map<String, LocalProgress>>> = _progress.asStateFlow()

    private val _actions = MutableStateFlow<Map<Key, List<OfflineAction>>>(emptyMap())
    val actions: StateFlow<Map<Key, List<OfflineAction>>> = _actions.asStateFlow()

    private val shows = mutableMapOf<Key, Map<String, OfflineShow>>()

    @Volatile private var loaded = false

    /** Where entries keep their subtitles and pictures. */
    private val filesBase = File(app.filesDir, "offline-files")

    /** Saved pictures by "ownerId:Type", as file:// addresses (rebuilt when the entries change). */
    @Volatile private var artMap: Map<String, String> = emptyMap()

    /** [artMap] and the smaller pictures saved with the shows (every episode's), for the offline pages. */
    @Volatile private var offlineArtMap: Map<String, String> = emptyMap()

    private fun rebuildArt(all: Map<Key, List<OfflineEntry>>) {
        val own = buildMap {
            for ((key, list) in all) for (e in list) {
                if (e.state == OfflineState.Failed) continue
                val dir = filesDir(key, e.itemId, create = false)
                for ((k, name) in e.art) if (k !in this) put(k, address(File(dir, name)))
            }
        }
        artMap = own
        offlineArtMap = buildMap {
            putAll(own)
            for (key in all.keys) for ((id, show) in shows(key)) {
                val dir = showDir(key, id, create = false)
                for ((k, name) in show.art) if (k !in this) put(k, address(File(dir, name)))
            }
        }
    }

    /** What File.toURI() gives, without asking the disk whether each picture is a folder. */
    private fun address(file: File): String = URI("file", null, file.absolutePath, null).toString()

    /** Reads every profile's files once. */
    suspend fun load() {
        if (loaded) return
        mutex.withLock {
            if (loaded) return
            withContext(Dispatchers.IO) {
                val entries = mutableMapOf<Key, List<OfflineEntry>>()
                val progress = mutableMapOf<Key, Map<String, LocalProgress>>()
                val actions = mutableMapOf<Key, List<OfflineAction>>()
                root.listFiles()?.filter { it.isDirectory }?.forEach { server ->
                    server.listFiles()?.filter { it.isDirectory }?.forEach { user ->
                        val key = Key(server.name, user.name)
                        read(File(user, ENTRIES), EntriesSerializer)?.let { entries[key] = it }
                        read(File(user, PROGRESS), ProgressSerializer)?.let { progress[key] = it }
                        read(File(user, ACTIONS), ActionsSerializer)?.let { actions[key] = it }
                    }
                }
                _entries.value = entries
                _progress.value = progress
                _actions.value = actions
                rebuildArt(entries)
            }
            loaded = true
        }
    }

    fun list(key: Key): List<OfflineEntry> = _entries.value[key].orEmpty()

    fun entry(key: Key, itemId: UUID): OfflineEntry? = list(key).firstOrNull { it.itemId == itemId.toString() }

    /** The entry the download engine knows as [downloadId], with its profile. */
    fun byDownloadId(downloadId: String): Pair<Key, OfflineEntry>? {
        for ((key, list) in _entries.value) list.firstOrNull { it.downloadId == downloadId }?.let { return key to it }
        return null
    }

    /** Profiles with something saved (or on its way). */
    fun keys(): Set<Key> = _entries.value.filterValues { it.isNotEmpty() }.keys

    /** Something to watch without the server. */
    fun hasDone(key: Key): Boolean = list(key).any { it.done }

    /** Changes [key]'s entries and saves them (when something did change). */
    suspend fun update(key: Key, transform: (List<OfflineEntry>) -> List<OfflineEntry>): List<OfflineEntry> {
        load()
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val now = list(key)
                val next = transform(now)
                if (next != now) {
                    // The pictures first: the pages redraw as soon as the entries change.
                    val all = _entries.value + (key to next)
                    rebuildArt(all)
                    _entries.value = all
                    write(File(dir(key), ENTRIES), EntriesSerializer, next)
                }
                next
            }
        }
    }

    /** One entry changed (when it's still there). */
    suspend fun edit(key: Key, itemId: String, transform: (OfflineEntry) -> OfflineEntry) {
        update(key) { list -> list.map { if (it.itemId == itemId) transform(it) else it } }
    }

    /** Takes entries away with their files (the engine removes the videos). */
    suspend fun remove(key: Key, itemIds: Set<String>) {
        if (itemIds.isEmpty()) return
        update(key) { list -> list.filter { it.itemId !in itemIds } }
        withContext(Dispatchers.IO) { itemIds.forEach { filesDir(key, it, create = false).deleteRecursively() } }
    }

    fun progressOf(key: Key, itemId: UUID): LocalProgress? = _progress.value[key]?.get(itemId.toString())

    /** Where someone stopped [itemId] here; [synced] when the server was told too. */
    suspend fun saveProgress(key: Key, itemId: UUID, positionTicks: Long, played: Boolean, synced: Boolean, at: Long = System.currentTimeMillis()) {
        load()
        mutex.withLock {
            val map = _progress.value[key].orEmpty() + (itemId.toString() to LocalProgress(positionTicks, played, at, synced))
            _progress.update { it + (key to map) }
            withContext(Dispatchers.IO) { write(File(dir(key), PROGRESS), ProgressSerializer, map) }
        }
    }

    /** Drops the progress the server now has (or that no longer matters). */
    suspend fun forgetProgress(key: Key, ids: Set<String>) {
        if (ids.isEmpty()) return
        mutex.withLock {
            val map = _progress.value[key].orEmpty() - ids
            _progress.update { it + (key to map) }
            withContext(Dispatchers.IO) { write(File(dir(key), PROGRESS), ProgressSerializer, map) }
        }
    }

    suspend fun markSynced(key: Key, ids: Set<String>) {
        if (ids.isEmpty()) return
        mutex.withLock {
            val map = _progress.value[key].orEmpty().mapValues { (id, p) -> if (id in ids) p.copy(synced = true) else p }
            _progress.update { it + (key to map) }
            withContext(Dispatchers.IO) { write(File(dir(key), PROGRESS), ProgressSerializer, map) }
        }
    }

    /** A favorite or watchlist change made offline (the latest one per title and kind wins). */
    suspend fun addAction(key: Key, action: OfflineAction) {
        load()
        mutex.withLock {
            val list = _actions.value[key].orEmpty().filter { !(it.itemId == action.itemId && it.kind == action.kind) } + action
            _actions.update { it + (key to list) }
            withContext(Dispatchers.IO) { write(File(dir(key), ACTIONS), ActionsSerializer, list) }
        }
    }

    suspend fun clearActions(key: Key, done: List<OfflineAction>) {
        if (done.isEmpty()) return
        mutex.withLock {
            val list = _actions.value[key].orEmpty() - done.toSet()
            _actions.update { it + (key to list) }
            withContext(Dispatchers.IO) { write(File(dir(key), ACTIONS), ActionsSerializer, list) }
        }
    }

    /** The show [seriesId] as saved with its episodes. */
    fun show(key: Key, seriesId: String): OfflineShow? = shows(key)[seriesId]

    private fun shows(key: Key): Map<String, OfflineShow> = synchronized(shows) {
        shows.getOrPut(key) { read(File(dir(key, create = false), SHOWS), ShowsSerializer).orEmpty() }
    }

    suspend fun saveShow(key: Key, show: OfflineShow) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val map = shows(key) + (show.series.id.toString() to show)
            synchronized(shows) { shows[key] = map }
            write(File(dir(key), SHOWS), ShowsSerializer, map)
            rebuildArt(_entries.value)
        }
    }

    /** Forgets shows with nothing saved any more, with their pictures. */
    suspend fun pruneShows(key: Key) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val keep = list(key).mapNotNull { it.seriesId }.toSet()
            val all = shows(key)
            val map = all.filterKeys { it in keep }
            synchronized(shows) { shows[key] = map }
            write(File(dir(key), SHOWS), ShowsSerializer, map)
            (all.keys - map.keys).forEach { showDir(key, it, create = false).deleteRecursively() }
            rebuildArt(_entries.value)
        }
    }

    /** A show's own folder for its episodes' pictures. */
    fun showDir(key: Key, seriesId: String, create: Boolean = true): File =
        File(filesBase, "${key.serverId}/${key.userId}/shows/$seriesId").also { if (create) it.mkdirs() }

    fun profile(key: Key): OfflineProfile? = read(File(dir(key, create = false), PROFILE), OfflineProfile.serializer())

    suspend fun saveProfile(key: Key, user: UserDto, me: SeedyMe?, watchlist: List<String>? = null, lastSync: Long? = null) = withContext(Dispatchers.IO) {
        val old = profile(key)
        write(
            File(dir(key), PROFILE), OfflineProfile.serializer(),
            OfflineProfile(user, me, watchlist ?: old?.watchlist.orEmpty(), lastSync ?: old?.lastSync ?: 0),
        )
    }

    /** The profile's small files (index, progress, profile). */
    private fun dir(key: Key, create: Boolean = true): File = File(File(root, key.serverId), key.userId).also { if (create) it.mkdirs() }

    /** An entry's own folder for its subtitles and pictures. */
    fun filesDir(key: Key, itemId: String, create: Boolean = true): File =
        File(filesBase, "${key.serverId}/${key.userId}/$itemId").also { if (create) it.mkdirs() }

    /** A saved file of [entry] (a subtitle, a picture), when it's there. */
    fun file(key: Key, entry: OfflineEntry, name: String): File? =
        name.takeIf { it.isNotEmpty() }?.let { File(filesDir(key, entry.itemId, create = false), it) }?.takeIf { it.exists() }

    /** Forgets everything saved for every profile (Settings › Delete all downloads; the engine empties its cache). */
    suspend fun clearAll() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val keys = _entries.value.keys
            _entries.value = _entries.value.mapValues { emptyList() }
            synchronized(shows) { for (key in keys) shows[key] = emptyMap() }
            rebuildArt(_entries.value)
            for (key in keys) {
                write(File(dir(key), ENTRIES), EntriesSerializer, emptyList())
                write(File(dir(key), SHOWS), ShowsSerializer, emptyMap())
            }
            filesBase.deleteRecursively()
        }
    }

    /**
     * A saved picture for [ownerId]'s [type] ("Primary", "Backdrop", "Thumb", "Logo"), as a file:// address: the
     * offline pages (and the online ones, which then don't download it again) draw it.
     */
    fun art(ownerId: UUID, type: String): String? = artMap["$ownerId:$type"]

    /** [art], and offline the episodes' smaller pictures saved with their show (online, the server's are sharper). */
    fun offlineArt(ownerId: UUID, type: String): String? = offlineArtMap["$ownerId:$type"]

    private fun <T> read(file: File, serializer: KSerializer<T>): T? =
        runCatching { if (file.exists()) json.decodeFromString(serializer, file.readText()) else null }.getOrNull()

    private fun <T> write(file: File, serializer: KSerializer<T>, value: T) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(serializer, value))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val ENTRIES = "entries.json"
        private const val PROGRESS = "progress.json"
        private const val PROFILE = "profile.json"
        private const val SHOWS = "shows.json"
        private const val ACTIONS = "actions.json"
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
        private val EntriesSerializer = ListSerializer(OfflineEntry.serializer())
        private val ProgressSerializer = MapSerializer(String.serializer(), LocalProgress.serializer())
        private val ActionsSerializer = ListSerializer(OfflineAction.serializer())
        private val ShowsSerializer = MapSerializer(String.serializer(), OfflineShow.serializer())
    }
}
