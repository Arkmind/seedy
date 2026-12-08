package io.github.arkmind.seedy.player.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.arkmind.seedy.core.data.DevicePrefs
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.player.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Keeps downloads going with the app closed: a foreground service with the progress notification while something
 * downloads, and a background job (waiting for Wi-Fi or a charger as the settings say) when Android doesn't let the
 * service start from the background.
 */
object DownloadWork {
    private const val KEEP = "seedy-offline-downloads"

    /** Downloads may run now: the service when Android allows it, else the job. */
    fun start(context: Context) {
        if (DownloadsService.running) return
        val ok = runCatching {
            ContextCompat.startForegroundService(context, Intent(context, DownloadsService::class.java))
        }.isSuccess
        if (!ok) keepGoing(context)
    }

    /** Picks downloads up again once the network (and charger) the settings ask for are there. */
    fun keepGoing(context: Context) {
        val s = DevicePrefs.get(context).current
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (s.downloadWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(s.downloadCharging)
            .setRequiresStorageNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<KeepDownloading>()
            .setConstraints(constraints)
            .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(KEEP, ExistingWorkPolicy.REPLACE, request)
    }

    /** Nothing left to fetch. */
    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(KEEP)
    }
}

/**
 * The job behind [DownloadWork.keepGoing]: starts the service if it may, else keeps the app alive while the downloads
 * run (a job gets about ten minutes), then asks to run again.
 */
@OptIn(UnstableApi::class)
class KeepDownloading(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (applicationContext !is CoreOwner) return Result.success()
        val core = (applicationContext as CoreOwner).core
        core.offline.load()
        val engine = withContext(Dispatchers.Main) { OfflineEngine.get(applicationContext) }
        // The manager reads its list on its own thread: give it a moment before asking what's left.
        repeat(20) { if (withContext(Dispatchers.Main) { engine.manager.isInitialized }) return@repeat; delay(250) }
        if (!withContext(Dispatchers.Main) { engine.unfinished() }) return Result.success()
        withContext(Dispatchers.Main) { DownloadWork.start(applicationContext) }
        if (DownloadsService.running) return Result.success()
        val until = System.currentTimeMillis() + 9 * 60_000L
        while (System.currentTimeMillis() < until) {
            delay(5_000)
            val left = withContext(Dispatchers.Main) { engine.unfinished() }
            if (!left) return Result.success()
            if (DownloadsService.running) return Result.success()
        }
        return Result.retry()
    }
}

/** The foreground service while something downloads: progress in the notification, Pause all there too. */
@OptIn(UnstableApi::class)
class DownloadsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        channel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = OfflineEngine.get(this)
        if (intent?.action == ACTION_PAUSE) engine.pauseAll()
        val shown = runCatching {
            ServiceCompat.startForeground(
                this, NOTIFICATION, notification(engine),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        }.isSuccess
        if (!shown) {
            stopSelf()
            DownloadWork.keepGoing(this)
            return START_NOT_STICKY
        }
        if (watcher?.isActive != true) watcher = scope.launch { watch(engine) }
        return START_NOT_STICKY
    }

    /** Refreshes the notification every second; stops once nothing is downloading. */
    private suspend fun watch(engine: OfflineEngine) {
        val nm = getSystemService(NotificationManager::class.java)
        var idle = 0
        while (scope.isActive) {
            delay(1000)
            val running = engine.manager.currentDownloads.any { it.state == Download.STATE_DOWNLOADING }
            idle = if (running) 0 else idle + 1
            // A few quiet seconds: the queue is done, paused, or waiting for Wi-Fi (the job picks that up).
            if (idle >= 3) {
                if (engine.unfinished()) DownloadWork.keepGoing(this) else DownloadWork.stop(this)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            nm?.notify(NOTIFICATION, notification(engine))
        }
    }

    // Android 15 limits how long a download service may run each day: stop, and the job takes over later.
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadWork.keepGoing(this)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(engine: OfflineEngine): Notification {
        val core = (applicationContext as CoreOwner).core
        val downloads = engine.manager.currentDownloads
        val now = downloads.firstOrNull { it.state == Download.STATE_DOWNLOADING }
        val left = downloads.count { it.state == Download.STATE_QUEUED || it.state == Download.STATE_DOWNLOADING }
        val entry = now?.let { core.offline.byDownloadId(it.request.id)?.second }
        val title = entry?.let { e ->
            val item = e.item
            if (item.seriesName != null) "${item.seriesName} · S${item.parentIndexNumber ?: 0} E${item.indexNumber ?: 0}" else item.name.orEmpty()
        }
        val waiting = engine.manager.notMetRequirements
        val text = when {
            now == null && waiting and Requirements.NETWORK_UNMETERED != 0 -> t("Waiting for Wi-Fi")
            now == null && waiting and Requirements.NETWORK != 0 -> t("Waiting for a connection")
            now == null && waiting and Requirements.DEVICE_CHARGING != 0 -> t("Waiting for a charger")
            left > 1 -> tn(left - 1, "{n} more after this", "{n} more after this", "n" to left - 1)
            else -> null
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val pause = PendingIntent.getService(
            this, 1, Intent(this, DownloadsService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title?.let { t("Downloading {title}", "title" to it) } ?: t("Downloads"))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, now?.percentDownloaded?.toInt()?.coerceIn(0, 100) ?: 0, now == null || now.percentDownloaded < 0)
            .setContentIntent(open)
            .addAction(0, t("Pause all"), pause)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val NOTIFICATION = 0x5eed_d1
        private const val CHANNEL = "downloads"
        private const val ACTION_PAUSE = "io.github.arkmind.seedy.downloads.PAUSE"

        @Volatile var running = false
            private set

        fun channel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, t("Downloads"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
    }
}
