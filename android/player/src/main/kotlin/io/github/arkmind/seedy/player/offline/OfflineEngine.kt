package io.github.arkmind.seedy.player.offline

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.DevicePrefs
import io.github.arkmind.seedy.core.data.DeviceSettings
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.core.offline.OfflineIndex
import io.github.arkmind.seedy.core.offline.OfflineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executor

/**
 * The videos kept for offline viewing: Media3's download manager fetches them one at a time (the server converts a
 * title in order, segment after segment) into a cache that never throws anything away, waits for Wi-Fi or a charger
 * when the settings ask, and picks up where it stopped. [OfflineIndex] follows what it does.
 */
@OptIn(UnstableApi::class)
class OfflineEngine private constructor(private val context: Context, private val core: SeedyCore) {
    private val index: OfflineIndex get() = core.offline
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val db = StandaloneDatabaseProvider(context)

    /** Settings · Downloads › Save downloads to, as it was when the engine started (it changes with nothing saved). */
    val volume: Int = DevicePrefs.get(context).current.downloadVolume.takeIf { it == 1 && memoryCard(context) != null } ?: 0
    val dir: File = File(if (volume == 1) memoryCard(context)!! else context.filesDir, "offline-media")
    val cache = SimpleCache(dir, NoOpCacheEvictor(), db)

    /** The server can take a while to convert the next part: long reads, and redirects to another address are fine. */
    val http: DefaultHttpDataSource.Factory = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(20_000)
        .setReadTimeoutMs(90_000)
        .setAllowCrossProtocolRedirects(true)

    /** One part after another on the download's own thread, so the server converts in order instead of jumping around. */
    private val inOrder = Executor { it.run() }

    val manager = DownloadManager(context, db, cache, http, inOrder).apply {
        maxParallelDownloads = 1
        minRetryCount = 8
    }

    /** What's playing reads from the device when it's there, and from the server otherwise (nothing is written). */
    val playback: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(http)
        .setCacheWriteDataSinkFactory(null)

    /** A title being downloaded: bytes so far, how far it is (0–100), and its full size once that's known. */
    data class Progress(val bytes: Long, val percent: Float, val total: Long)

    private val _live = MutableStateFlow<Map<String, Progress>>(emptyMap())

    /** What's downloading right now, by download id; refreshed every second. */
    val live: StateFlow<Map<String, Progress>> = _live.asStateFlow()

    private val _waiting = MutableStateFlow(0)

    /** Requirements not met while something waits ([Requirements.NETWORK_UNMETERED], [Requirements.DEVICE_CHARGING]…). */
    val waiting: StateFlow<Int> = _waiting.asStateFlow()

    private var ticker: Job? = null

    init {
        apply(DevicePrefs.get(context).current)
        scope.launch {
            DevicePrefs.get(context).flow.map { requirements(it) }.distinctUntilChanged().collect { manager.requirements = it }
        }
        manager.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) = reconcile()

            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                follow(download)
                if (download.state == Download.STATE_DOWNLOADING) tick()
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                _live.value = _live.value - download.request.id
            }

            override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements, notMetRequirements: Int) {
                _waiting.value = notMetRequirements
            }

            override fun onWaitingForRequirementsChanged(downloadManager: DownloadManager, waitingForRequirements: Boolean) {
                // The service stops while nothing can run; the worker starts things again once the network or charger is back.
                if (waitingForRequirements) DownloadWork.keepGoing(context)
            }
        })
        manager.resumeDownloads()
    }

    private fun apply(settings: DeviceSettings) {
        manager.requirements = requirements(settings)
    }

    /** Settings · Downloads › When: Wi-Fi (else any network), a charger if asked, and room on the device. */
    private fun requirements(s: DeviceSettings): Requirements {
        var flags = (if (s.downloadWifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK) or Requirements.DEVICE_STORAGE_NOT_LOW
        if (s.downloadCharging) flags = flags or Requirements.DEVICE_CHARGING
        return Requirements(flags)
    }

    /** Keeps an entry's state in step with its download. */
    private fun follow(download: Download) {
        val id = download.request.id
        val state = when (download.state) {
            Download.STATE_QUEUED, Download.STATE_RESTARTING -> OfflineState.Queued
            Download.STATE_DOWNLOADING -> OfflineState.Downloading
            Download.STATE_STOPPED -> OfflineState.Paused
            Download.STATE_COMPLETED -> OfflineState.Done
            Download.STATE_FAILED -> OfflineState.Failed
            else -> return
        }
        scope.launch {
            index.load()
            val (key, entry) = index.byDownloadId(id) ?: return@launch
            val bytes = download.bytesDownloaded.takeIf { b -> b > 0 } ?: entry.size
            // Already known: every finished download comes by here at each launch.
            if (entry.state == state && (state != OfflineState.Done || entry.size == bytes)) return@launch
            index.edit(key, entry.itemId) {
                when (state) {
                    OfflineState.Done -> it.copy(
                        state = state, size = bytes,
                        doneAt = it.doneAt.takeIf { d -> d > 0 } ?: System.currentTimeMillis(),
                    )
                    else -> it.copy(state = state)
                }
            }
            if (state == OfflineState.Done && entry.state != OfflineState.Done) {
                _live.value = _live.value - id
                OfflineDownloads.finished(core, key, entry, download.request.data.takeIf { it.isNotEmpty() }?.decodeToString())
            }
        }
    }

    /** At launch: entries the manager no longer knows failed; downloads without an entry go. */
    private fun reconcile() {
        scope.launch {
            index.load()
            val known = withContext(Dispatchers.IO) {
                buildMap {
                    manager.downloadIndex.getDownloads().use { c -> while (c.moveToNext()) put(c.download.request.id, c.download) }
                }
            }
            for (key in index.keys()) {
                for (e in index.list(key)) {
                    val d = known[e.downloadId]
                    if (d == null && e.state != OfflineState.Failed) index.edit(key, e.itemId) { it.copy(state = OfflineState.Failed) }
                    else if (d != null) follow(d)
                }
            }
            val ids = index.keys().flatMap { k -> index.list(k).map { it.downloadId } }.toSet()
            known.keys.filter { it !in ids }.forEach { manager.removeDownload(it) }
            if (unfinished()) DownloadWork.keepGoing(context)
        }
    }

    private fun tick() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val running = manager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }
                _live.value = running.associate { d ->
                    val pct = d.percentDownloaded.takeIf { it >= 0 } ?: 0f
                    val total = d.contentLength.takeIf { it > 0 }
                        ?: if (pct > 3f) (d.bytesDownloaded / (pct / 100f)).toLong() else 0L
                    d.request.id to Progress(d.bytesDownloaded, pct, total)
                }
                if (running.isEmpty()) break
                delay(1000)
            }
        }
    }

    /** Something still to fetch (queued, running or paused by the person). */
    fun unfinished(): Boolean = manager.currentDownloads.any { it.state != Download.STATE_COMPLETED && it.state != Download.STATE_FAILED }

    fun add(request: DownloadRequest) {
        manager.addDownload(request)
        DownloadWork.start(context)
    }

    fun pause(downloadId: String) = manager.setStopReason(downloadId, STOP_PAUSED)

    fun resume(downloadId: String) {
        manager.setStopReason(downloadId, Download.STOP_REASON_NONE)
        DownloadWork.start(context)
    }

    /** Downloads → Pause all / Resume all. */
    fun pauseAll() = manager.setStopReason(null, STOP_PAUSED)

    fun resumeAll() {
        manager.setStopReason(null, Download.STOP_REASON_NONE)
        DownloadWork.start(context)
    }

    fun remove(downloadId: String) = manager.removeDownload(downloadId)

    fun removeAll() = manager.removeAllDownloads()

    /** The finished download as the player opens it (its address, cache key and kind). */
    fun download(downloadId: String): Download? =
        manager.currentDownloads.firstOrNull { it.request.id == downloadId } ?: manager.downloadIndex.getDownload(downloadId)

    /** The device's room: everything, what's free, and what Seedy's downloads take. */
    data class Storage(val total: Long, val free: Long, val seedy: Long)

    suspend fun storage(): Storage = withContext(Dispatchers.IO) {
        val stat = runCatching { StatFs(dir.absolutePath) }.getOrNull()
        val files = File(context.filesDir, "offline-files").walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        Storage(stat?.totalBytes ?: 0, stat?.availableBytes ?: 0, cache.cacheSpace + files)
    }

    private fun release() {
        scope.coroutineContext[Job]?.cancel()
        manager.release()
        cache.release()
        db.close()
    }

    companion object {
        /** A download the person paused (Media3 leaves it stopped until the reason is cleared). */
        const val STOP_PAUSED = 1

        @Volatile private var instance: OfflineEngine? = null

        fun get(context: Context): OfflineEngine = instance ?: synchronized(this) {
            instance ?: OfflineEngine(context.applicationContext, (context.applicationContext as CoreOwner).core).also { instance = it }
        }

        /** Already running (screens don't start the engine just to look). */
        fun peek(): OfflineEngine? = instance

        /** Settings · Downloads › Save downloads to changed while nothing is saved: the next start uses the new place. */
        fun restart(context: Context) = synchronized(this) {
            instance?.release()
            instance = null
            get(context)
        }

        /**
         * Videos on the device, whether or not a title still goes with them (a removal cut short leaves some: the engine
         * clears those as it starts).
         */
        fun hasVideos(context: Context): Boolean =
            listOfNotNull(context.filesDir, memoryCard(context)).any { root -> File(root, "offline-media").walk().any { it.name.endsWith(".exo") } }

        /** A memory card the app may write to, when one is in. */
        fun memoryCard(context: Context): File? =
            ContextCompat.getExternalFilesDirs(context, null).drop(1)
                .firstOrNull { it != null && Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
    }
}
