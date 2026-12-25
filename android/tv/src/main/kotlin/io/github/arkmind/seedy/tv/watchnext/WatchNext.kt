package io.github.arkmind.seedy.tv.watchnext

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.tv.TvContract
import android.media.tv.TvContract.WatchNextPrograms
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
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
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.format.Images
import io.github.arkmind.seedy.core.home.WatchNextEntry
import io.github.arkmind.seedy.core.home.watchNext
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.core.session.SessionState
import io.github.arkmind.seedy.core.session.UserSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.concurrent.TimeUnit

/**
 * Settings · Home screen › "Continue watching on the Google TV home" (this TV). The profile signed in last on this TV
 * gets its titles in progress, then its next episodes, in the home screen's Continue watching row (Android TV's "Play
 * next"), through Android's Watch Next programs. The row is refreshed when the app goes to the background, when the
 * profile or the setting changes, and every hour (to catch what was watched elsewhere). It only ever holds one
 * profile's cards: anyone else's go as soon as another profile opens. A card plays its title as that profile
 * ([WatchNextLinks]).
 */
object WatchNext {
    private const val Now = "watch-next"
    private const val Hourly = "watch-next-hourly"
    private const val InProgress = 8
    private const val UpNext = 4
    private const val ArtWidth = 720

    /** One refresh at a time (the hourly one and the app's may meet). */
    private val lock = Mutex()

    /** How [who] says someone is signed in. */
    private const val SignedIn = "in:"

    /** Seconds before the row's first refresh once Seedy opens. */
    internal const val AfterOpening = 60L

    /** What the row was last put in step with (the setting, [who]) since Seedy opened. */
    private var last: Pair<Boolean, String>? = null

    /**
     * How long the row's refresh waits as [last] becomes [now], in seconds. Seedy just opened: Home needs the server and
     * the processor first, and the row was refreshed when Seedy was last left. The setting turned on, another profile or
     * none any more: at once. Null: nothing changed, only the screens started over (in another language).
     */
    internal fun wait(last: Pair<Boolean, String>?, now: Pair<Boolean, String>): Long? = when {
        now == last -> null
        last == null && now.second.startsWith(SignedIn) -> AfterOpening
        else -> 0
    }

    /** Keeps the row in step with the setting and whoever is signed in while [activity] lives; refreshes it on leaving. */
    fun watch(activity: ComponentActivity, core: SeedyCore) {
        val context = activity.applicationContext
        activity.lifecycleScope.launch {
            combine(core.device.flow.map { it.googleTvContinue }, core.sessions.state.map(::who)) { on, who -> who?.let { on to it } }
                .filterNotNull()
                .distinctUntilChanged()
                .collectLatest { now ->
                    val wait = wait(last, now) ?: return@collectLatest
                    if (now.first) {
                        start(context, wait)
                        // Another profile opened: the cards of the one before go now, not once the new ones are ready.
                        withContext(Dispatchers.IO) { lock.withLock { lastProfile(context, core) } }
                    } else {
                        stop(context)
                    }
                    // (Last: cut short by another change, it's still to be done.)
                    last = now
                }
        }
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            // A few seconds later: the player reports where it stopped as it closes.
            if (event == Lifecycle.Event.ON_STOP && core.device.current.googleTvContinue) refresh(context, delaySeconds = 5)
        })
    }

    /** Who the row is for, as far as changes go (null while the app starts). */
    private fun who(state: SessionState): String? = when (state) {
        SessionState.Starting -> null
        SessionState.NoServer -> "none"
        is SessionState.SignedOut -> "out:" + state.server.id
        is SessionState.Unreachable -> "away:" + state.server.id
        is SessionState.SignedIn -> SignedIn + state.session.server.id + ":" + state.session.account.userId
        is SessionState.Offline -> "offline:" + state.session.server.id
    }

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** A refresh as soon as the network allows (one waiting at most). */
    private fun refresh(context: Context, delaySeconds: Long = 0) {
        val request = OneTimeWorkRequestBuilder<WatchNextWorker>().setConstraints(online).setInitialDelay(delaySeconds, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork(Now, ExistingWorkPolicy.REPLACE, request)
    }

    private fun start(context: Context, delaySeconds: Long) {
        val hourly = PeriodicWorkRequestBuilder<WatchNextWorker>(1, TimeUnit.HOURS).setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(Hourly, ExistingPeriodicWorkPolicy.KEEP, hourly)
        refresh(context, delaySeconds)
    }

    /** The setting is off: no more refreshes, and Seedy's cards leave the home screen. */
    private suspend fun stop(context: Context) {
        WorkManager.getInstance(context).run {
            cancelUniqueWork(Hourly)
            cancelUniqueWork(Now)
        }
        withContext(Dispatchers.IO) { lock.withLock { clear(context) } }
    }

    /**
     * The profile signed in last on this TV, which the row is for, once anyone else's cards are gone. Null when there's
     * none: the row is then empty. Called with the [lock].
     */
    private suspend fun lastProfile(context: Context, core: SeedyCore): Pair<SavedServer, SavedAccount>? {
        val server = core.store.current().currentServer
        val account = server?.account(server.lastUserId)
        if (account == null) {
            clear(context)
            return null
        }
        val own = keyOf(server.id, account.userId)
        runCatching {
            val resolver = context.contentResolver
            for (row in rows(resolver)) if (row.key?.startsWith(own) != true) delete(resolver, row)
        }.onFailure { Log.w("WatchNext", "Another profile's cards couldn't be removed", it) }
        return server to account
    }

    /**
     * Puts the row in step: the last profile's titles while it can be reached; none once it's signed out (or the
     * setting is off). A server that doesn't answer leaves that profile's cards as they were.
     */
    suspend fun sync(context: Context, core: SeedyCore): Unit = withContext(Dispatchers.IO) {
        lock.withLock<Unit> {
            if (!core.device.current.googleTvContinue) return@withLock clear(context)
            val (server, account) = lastProfile(context, core) ?: return@withLock
            // Without the app open, nothing has set the language yet: the titles come in the one it showed last.
            if (core.sessions.state.value == SessionState.Starting) I18n.load(context, I18n.resolve(core.store.current().lang))
            val session = try {
                core.sessions.background(server, account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidStatusException) {
                if (e.status == 401) null else return@withLock
            } catch (_: Exception) {
                return@withLock
            } ?: return@withLock clear(context)
            val entries = try {
                session.watchNext(InProgress, UpNext)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withLock
            }
            try {
                publish(context, session, entries)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("WatchNext", "The home screen's row couldn't be updated", e)
            }
        }
    }

    private class Row(val id: Long, val key: String?, val browsable: Boolean, val engaged: Long)

    private fun rows(resolver: ContentResolver): List<Row> {
        val columns = arrayOf(
            WatchNextPrograms._ID, WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, WatchNextPrograms.COLUMN_BROWSABLE,
            WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
        )
        // Android only lets an app see its own programs, and refuses a selection.
        return resolver.query(WatchNextPrograms.CONTENT_URI, columns, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) add(Row(c.getLong(0), c.getString(1), c.getInt(2) != 0, c.getLong(3)))
            }
        }.orEmpty()
    }

    private fun delete(resolver: ContentResolver, row: Row) {
        resolver.delete(TvContract.buildWatchNextProgramUri(row.id), null, null)
    }

    /** A card's name in the row starts with whose it is: [server]'s profile [user]. */
    private fun keyOf(server: String, user: String, item: String = "") = "$server:$user:$item"

    /** A card for the row. [values] also saves its picture, which can take a while: only asked for when it's written. */
    internal class Card(val key: String, val engaged: Long, val values: () -> ContentValues)

    /** Makes the row these [cards]. The ones to remove go first: writing the new ones takes time, and may fail midway. */
    internal suspend fun show(resolver: ContentResolver, cards: List<Card>) {
        val wanted = cards.mapTo(mutableSetOf()) { it.key }
        val existing = mutableMapOf<String, Row>()
        for (row in rows(resolver)) {
            if (row.key != null && row.key in wanted && row.key !in existing) existing[row.key] = row else delete(resolver, row)
        }
        for (card in cards) {
            // Another profile opened meanwhile: the rest of these cards would only be in its way.
            currentCoroutineContext().ensureActive()
            val row = existing[card.key]
            // Removed from the row by the person: it comes back only once they play it again.
            if (row != null && !row.browsable && card.engaged <= row.engaged) continue
            val values = card.values()
            if (row != null && row.browsable) {
                resolver.update(TvContract.buildWatchNextProgramUri(row.id), values, null, null)
            } else {
                if (row != null) delete(resolver, row)
                resolver.insert(WatchNextPrograms.CONTENT_URI, values)
            }
        }
    }

    private suspend fun publish(context: Context, session: UserSession, entries: List<WatchNextEntry>) {
        val images = Images(session.api)
        val episodeImages = (session.seedy?.prefs?.custom?.get("home.episodeImages") as? JsonPrimitive)?.content != "false"
        val art = mutableSetOf<String>()
        val cards = entries.map { entry ->
            val key = keyOf(session.server.id, session.account.userId, entry.item.id.toString())
            Card(key, entry.lastEngaged) {
                val picture = images.landscape(entry.item, ArtWidth, episodeImages)?.let { WatchNextArt.save(context, it) }
                picture?.let(art::add)
                values(context, session, entry, key, picture)
            }
        }
        show(context.contentResolver, cards)
        WatchNextArt.keepOnly(context, art)
    }

    private fun values(context: Context, session: UserSession, entry: WatchNextEntry, key: String, picture: String?): ContentValues {
        val item = entry.item
        val episode = item.type == BaseItemKind.EPISODE
        val link = WatchNextLink(session.server.id, session.account.userId, item.id)
        return ContentValues().apply {
            put(
                WatchNextPrograms.COLUMN_TYPE,
                when (item.type) {
                    BaseItemKind.MOVIE -> WatchNextPrograms.TYPE_MOVIE
                    BaseItemKind.EPISODE -> WatchNextPrograms.TYPE_TV_EPISODE
                    else -> WatchNextPrograms.TYPE_CLIP
                },
            )
            put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, if (entry.next) WatchNextPrograms.WATCH_NEXT_TYPE_NEXT else WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
            put(WatchNextPrograms.COLUMN_TITLE, (if (episode) item.seriesName else null) ?: item.name.orEmpty())
            put(WatchNextPrograms.COLUMN_EPISODE_TITLE, if (episode) item.name else null)
            put(WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, if (episode) item.parentIndexNumber?.toString() else null)
            put(WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, if (episode) item.indexNumber?.toString() else null)
            put(WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, item.overview?.take(300))
            put(WatchNextPrograms.COLUMN_RELEASE_DATE, item.productionYear?.toString())
            put(WatchNextPrograms.COLUMN_POSTER_ART_URI, picture?.let { WatchNextArt.uri(context, it).toString() })
            put(WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, WatchNextPrograms.ASPECT_RATIO_16_9)
            putMillis(WatchNextPrograms.COLUMN_DURATION_MILLIS, item.runTimeTicks)
            putMillis(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, if (entry.next) null else item.userData?.playbackPositionTicks)
            put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, entry.lastEngaged)
            put(WatchNextPrograms.COLUMN_INTENT_URI, WatchNextLinks.intentUri(context, link))
            put(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, key)
            put(WatchNextPrograms.COLUMN_CONTENT_ID, item.id.toString())
        }
    }

    /** Jellyfin's ticks (100 ns) as the milliseconds Android wants; none when unknown. */
    private fun ContentValues.putMillis(column: String, ticks: Long?) {
        val ms = ticks?.takeIf { it > 0 }?.div(10_000)?.coerceAtMost(Int.MAX_VALUE.toLong())
        if (ms != null) put(column, ms.toInt()) else putNull(column)
    }

    /** Seedy's cards leave the home screen. */
    private fun clear(context: Context) {
        runCatching { context.contentResolver.delete(WatchNextPrograms.CONTENT_URI, null, null) }
        WatchNextArt.keepOnly(context, emptySet())
    }
}

/** A refresh of the TV home screen's row (right away, or the hourly one). */
class WatchNextWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val core = (applicationContext as? CoreOwner)?.core ?: return Result.success()
        WatchNext.sync(applicationContext, core)
        return Result.success()
    }
}
