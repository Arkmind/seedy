package io.github.arkmind.seedy.player.offline

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.DevicePrefs
import io.github.arkmind.seedy.core.data.DeviceSettings
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineIndex
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.SmartRules
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.watchlist.WatchlistApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

/**
 * Settings · Downloads › Smart Download: keeps what the profile is likely to watch next on the device ([SmartRules]
 * decides what), fetched in the background when the When settings allow (Wi-Fi, a charger), and tidies up: watched
 * titles go after the chosen delay (favorites stay), and the oldest watched ones go first when downloads pass the
 * "Use up to" limit.
 */
object SmartDownload {
    private const val PERIODIC = "seedy-smart-download"
    private const val SOON = "seedy-smart-download-soon"
    private val gb = 1_000_000_000L

    private fun constraints(s: DeviceSettings) = Constraints.Builder()
        .setRequiredNetworkType(if (s.downloadWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresCharging(s.downloadCharging)
        .setRequiresStorageNotLow(true)
        .setRequiresBatteryNotLow(true)
        .build()

    /** Every few hours while Smart Download is on (and the tidy-up even when it's off); call after a settings change. */
    fun schedule(context: Context) {
        val s = DevicePrefs.get(context).current
        val wm = WorkManager.getInstance(context)
        val request = PeriodicWorkRequestBuilder<SmartWorker>(6, TimeUnit.HOURS).setConstraints(constraints(s)).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** In a minute: an episode just finished, or the settings changed. */
    fun soon(context: Context) {
        val s = DevicePrefs.get(context).current
        val request = OneTimeWorkRequestBuilder<SmartWorker>().setInitialDelay(1, TimeUnit.MINUTES).setConstraints(constraints(s)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
    }

    /** What Smart Download chose and took away this time (for the tests and the log). */
    data class Outcome(val added: Int, val removed: Int)

    /** One pass for [session]'s profile: tidy up, then (when on) fill Smart Download's space. */
    suspend fun run(context: Context, session: UserSession): Outcome = withContext(Dispatchers.IO) {
        val core = (context.applicationContext as CoreOwner).core
        val index = core.offline
        index.load()
        val key = OfflineSync.keyOf(session)
        // The server's marks first, so "watched" below is up to date.
        if (key in index.keys()) runCatching { OfflineSync.run(session, index) }
        val s = DevicePrefs.get(context).current
        var removed = tidy(context, core, key, s)
        if (!s.smartDownload) return@withContext Outcome(0, removed)
        val quality = DownloadQuality.of(s.downloadQuality)
        val candidates = runCatching { candidates(session, s) }.getOrNull() ?: return@withContext Outcome(0, removed)
        val sized = OfflineDownloads.withSources(session, candidates.map { it.item }).associateBy { it.id }
        val plan = SmartRules.plan(candidates, index.list(key), s.smartSpaceGb * gb) { OfflineDownloads.bytes(sized[it.id] ?: it, quality) }
        if (plan.remove.isNotEmpty()) {
            OfflineDownloads.remove(context, key, plan.remove.toSet())
            removed += plan.remove.size
        }
        val added = if (plan.add.isEmpty()) 0 else OfflineDownloads.add(
            context, session, plan.add.map { sized[it.item.id] ?: it.item }, quality, smart = true,
            reasons = plan.add.associate { it.item.id to it.reason },
        )
        Outcome(added, removed)
    }

    /** What Smart Download may pick from, most likely first (see [SmartRules.candidates]). */
    private suspend fun candidates(session: UserSession, s: DeviceSettings): List<SmartRules.Candidate> {
        val api = session.api
        val userId = session.userId
        val fields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.DATE_CREATED, ItemFields.OVERVIEW)
        // The shows being watched, most recent first: where each stands (Next up, an episode half-watched included).
        // Only shows played lately count, so one started months ago and left doesn't come back, and only once an
        // episode was watched to the end, so one only sampled doesn't either.
        val watching = if (!s.smartNext && !s.smartNew) emptyList() else buildList {
            val nextUp = api.showApi.getNextUp(
                userId = userId, limit = SmartRules.MAX_SHOWS * 3, enableUserData = true, enableResumable = true, enableRewatching = false,
                nextUpDateCutoff = LocalDateTime.now(ZoneOffset.UTC).minusDays(SmartRules.RECENT_DAYS),
                fields = fields, enableTotalRecordCount = false,
            ).content.items
            for (next in nextUp) {
                if (size == SmartRules.MAX_SHOWS) break
                val seriesId = next.seriesId ?: continue
                val finished = runCatching {
                    api.libraryApi.getItems(
                        userId = userId, parentId = seriesId, includeItemTypes = listOf(BaseItemKind.EPISODE), recursive = true,
                        filters = listOf(ItemFilter.IS_PLAYED), limit = 1, enableTotalRecordCount = false,
                    ).content.items.isNotEmpty()
                }.getOrDefault(false)
                if (finished) add(next)
            }
        }
        val shows = watching.mapNotNull { next ->
            val seriesId = next.seriesId ?: return@mapNotNull null
            val following = runCatching {
                api.showApi.getEpisodes(
                    seriesId = seriesId, userId = userId, startItemId = next.id, limit = s.smartAhead + 1, isMissing = false,
                    enableUserData = true, fields = fields,
                ).content.items
            }.getOrDefault(emptyList())
            SmartRules.Show(seriesId.toString(), (listOf(next) + following).distinctBy { it.id })
        }
        val followed = watching.mapNotNull { it.seriesId }.toSet()
        // Episodes added in the last few days to shows the profile watches (the rules keep the ones each show is up to).
        val new = if (!s.smartNew) emptyList() else runCatching {
            val since = System.currentTimeMillis() - 4 * 24 * 3600_000L
            api.libraryApi.getLatestMedia(
                userId = userId, includeItemTypes = listOf(BaseItemKind.EPISODE), groupItems = false, limit = 30,
                isPlayed = false, fields = fields, enableUserData = true,
            ).content.filter { e ->
                e.seriesId in followed && (e.dateCreated?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0) >= since
            }
        }.getOrDefault(emptyList())
        // The top of the watchlist: a movie as it is, a show from its next episode.
        val watchlist = if (!s.smartWatchlist || session.seedy?.watchlist != true) emptyList() else runCatching {
            WatchlistApi(api).list().mapNotNull { it.item }.take(s.smartWatchlistCount).mapNotNull { item ->
                when (item.type) {
                    BaseItemKind.MOVIE -> item
                    BaseItemKind.SERIES -> api.showApi.getNextUp(userId = userId, seriesId = item.id, limit = 1, enableResumable = true, fields = fields)
                        .content.items.firstOrNull()
                        ?: api.showApi.getEpisodes(seriesId = item.id, userId = userId, limit = 1, isMissing = false, fields = fields).content.items.firstOrNull()
                    else -> null
                }
            }
        }.getOrDefault(emptyList())
        // Like the last movies finished: titles the server finds similar, not seen yet.
        val picks = if (!s.smartPicks) emptyList() else runCatching {
            val finished = api.libraryApi.getItems(
                userId = userId, includeItemTypes = listOf(BaseItemKind.MOVIE), recursive = true, filters = listOf(ItemFilter.IS_PLAYED),
                sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING), limit = 3, enableTotalRecordCount = false,
            ).content.items
            finished.flatMap { f ->
                runCatching {
                    api.libraryApi.getSimilarItems(itemId = f.id, userId = userId, limit = 6, fields = fields).content.items
                }.getOrDefault(emptyList())
            }.filter { it.type == BaseItemKind.MOVIE && it.userData?.played != true }.distinctBy { it.id }.take(s.smartPicksCount)
        }.getOrDefault(emptyList())
        return SmartRules.candidates(shows, s.smartAhead, new, watchlist, picks, next = s.smartNext)
    }

    /**
     * Settings · Downloads › Remove what I've watched (favorites stay) and Use up to (the oldest watched go first).
     * Returns how many titles went.
     */
    suspend fun tidy(context: Context, core: SeedyCore, key: OfflineIndex.Key, s: DeviceSettings = DevicePrefs.get(context).current): Int {
        val index = core.offline
        val entries = index.list(key)
        val now = System.currentTimeMillis()
        val watched = entries.filter { it.done && watchedAt(index, key, it) != null && it.item.userData?.isFavorite != true }
        val gone = mutableSetOf<String>()
        if (s.removeWatchedDays >= 0) {
            val after = s.removeWatchedDays * 24 * 3600_000L
            watched.filter { now - (watchedAt(index, key, it) ?: now) >= after }.mapTo(gone) { it.itemId }
        }
        if (s.downloadLimitGb > 0) {
            var used = entries.filter { it.itemId !in gone }.sumOf { it.size }
            for (e in watched.filter { it.itemId !in gone }.sortedBy { watchedAt(index, key, it) }) {
                if (used <= s.downloadLimitGb * gb) break
                gone += e.itemId
                used -= e.size
            }
        }
        OfflineDownloads.remove(context, key, gone)
        return gone.size
    }

    /** When [entry] was watched to the end since it was downloaded (here or on the server), or null. A title
     *  downloaded to watch again stays until it is (so not while it's in progress). */
    fun watchedAt(index: OfflineIndex, key: OfflineIndex.Key, entry: OfflineEntry): Long? {
        val local = index.progressOf(key, entry.id)
        val at = if (local != null && local.played) {
            local.at
        } else {
            val data = entry.item.userData ?: return null
            if (data.played != true || data.playbackPositionTicks > 0) return null
            data.lastPlayedDate?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: return null
        }
        return at.takeIf { it >= entry.addedAt }
    }

    /** When a watched title goes (Downloads › "watched · goes in 3 days"), or null when it stays. */
    fun goesAt(index: OfflineIndex, key: OfflineIndex.Key, entry: OfflineEntry, s: DeviceSettings): Long? {
        if (s.removeWatchedDays < 0 || entry.item.userData?.isFavorite == true) return null
        return watchedAt(index, key, entry)?.plus(s.removeWatchedDays * 24 * 3600_000L)
    }
}

/** The background pass: the profile the app opens on this device (its last one), when its server answers. */
class SmartWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val core = (applicationContext as? CoreOwner)?.core ?: return Result.success()
        val data = core.store.current()
        val server = data.currentServer ?: return Result.success()
        val account = server.account(server.lastUserId) ?: return Result.success()
        val session = runCatching { core.sessions.background(server, account) }.getOrNull() ?: return Result.success()
        runCatching { SmartDownload.run(applicationContext, session) }
        return Result.success()
    }
}
