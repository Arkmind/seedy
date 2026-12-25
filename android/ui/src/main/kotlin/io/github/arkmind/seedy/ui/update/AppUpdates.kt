package io.github.arkmind.seedy.ui.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.requestAppUpdateInfo
import io.github.arkmind.seedy.core.data.io
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.isTelevision
import io.github.arkmind.seedy.core.photos.bytesLabel
import io.github.arkmind.seedy.core.update.InstallState
import io.github.arkmind.seedy.core.update.ApkInstaller
import io.github.arkmind.seedy.core.update.Release
import io.github.arkmind.seedy.core.update.Releases
import io.github.arkmind.seedy.core.update.UpdateOffer
import io.github.arkmind.seedy.core.update.UpdateStore
import io.github.arkmind.seedy.core.update.playFirst
import io.github.arkmind.seedy.core.update.versionNameOf
import io.github.arkmind.seedy.ui.components.openUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * The apps' "is there a newer Seedy?" check (phone and TV): at each launch, when the app comes back to the front after
 * 6 hours (TVs keep apps running in the background for days instead of closing them), and from Settings › About Seedy
 * ([checkNow]). The app from Google Play asks Play (which also gives the size), then GitHub's releases when Play can't
 * tell, as on every TV ([playFirst]); the APK asks GitHub's releases. Either way the update screen's list comes from the
 * release's description on GitHub. Debug builds never check.
 */
object AppUpdates {
    /** The update to offer, until it's answered (Update or Later). */
    var offer by mutableStateOf<UpdateOffer?>(null)
        private set

    /** Settings' "Check for updates": what its last press found (a newer version is [offer]). */
    var manual by mutableStateOf(UpdateCheck.Idle)
        private set

    /** Settings asked for the check and is still open: the offer shows over it, not only at the top of the app. */
    var asked by mutableStateOf(false)
        private set

    /** The installed version's name ("0.4.6"). */
    var installed = ""
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var download: Job? = null
    private var checking: Job? = null
    /** When this run last got an answer ([SystemClock.elapsedRealtime], which counts the TV's standby too). */
    private var checkedAt: Long? = null
    /** How long each try of a check waits first. */
    private val tries = listOf(0L, 15_000L, 60_000L)
    /** And at launch, the first one more: Home's rows and pictures come before an update. */
    private const val AtLaunch = 10_000L
    /** How long Google Play gets to answer. */
    private const val PlayAnswer = 15_000L

    /**
     * Checks when the app comes to the front (ON_START): always on a [launch], and otherwise unless this run got an
     * answer less than [UpdateStore.RecheckMs] ago. Nothing to do while there's an offer. A failed check tries again a
     * little later (a TV back from standby is often still joining its Wi-Fi), then at the next ON_START.
     */
    fun start(context: Context, launch: Boolean) {
        val app = context.applicationContext
        if (!available(app)) return
        if (offer != null || checking?.isActive == true || download?.isActive == true) return
        if (!launch) checkedAt?.let { if (SystemClock.elapsedRealtime() - it < UpdateStore.RecheckMs) return }
        manual = UpdateCheck.Idle
        checking = scope.launch {
            if (launch) delay(AtLaunch)
            for (wait in tries) {
                delay(wait)
                val answer = runCatching { check(app) }
                if (answer.isSuccess) {
                    checkedAt = SystemClock.elapsedRealtime()
                    offer = answer.getOrNull()
                    return@launch
                }
            }
        }
    }

    /** Whether this build checks for updates (debug builds don't). */
    fun available(context: Context): Boolean = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    /** Settings' "Check for updates": asks now, and offers a version answered "Later" to as well. */
    fun checkNow(context: Context) {
        val app = context.applicationContext
        if (!available(app) || manual == UpdateCheck.Checking) return
        asked = true
        if (offer != null) return
        checking?.cancel()
        manual = UpdateCheck.Checking
        checking = scope.launch {
            val answer = runCatching { check(app, snoozedToo = true) }
            ensureActive()
            if (answer.isSuccess) checkedAt = SystemClock.elapsedRealtime()
            offer = answer.getOrNull()
            manual = when {
                answer.isFailure -> UpdateCheck.Failed
                offer == null -> UpdateCheck.UpToDate
                else -> UpdateCheck.Idle
            }
        }
    }

    /** Settings closed: an offer waits for the top of the app, as usual. */
    fun leftSettings() {
        asked = false
    }

    private suspend fun check(context: Context, snoozedToo: Boolean = false): UpdateOffer? {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        installed = info.versionName.orEmpty()
        val code = info.code()
        val store = UpdateStore(context)
        val now = System.currentTimeMillis()
        val offer = if (fromPlay(context)) {
            playFirst(context.isTelevision(), play = { playOffer(context, store) }, gitHub = { newest(code)?.playPageOffer() })
        } else {
            newest(code)?.offer()
        }
        return offer?.takeIf { it.code > code && (snoozedToo || !store.snoozed(it.code, now)) }
    }

    private suspend fun newest(installed: Long): Release? =
        Releases.newest(io { Releases.fetch() } ?: error("GitHub can't be reached"), installed)

    /** What Google Play says about Seedy's update; fails when it can't say, or takes too long. */
    internal suspend fun playInfo(manager: AppUpdateManager): AppUpdateInfo =
        withTimeoutOrNull(PlayAnswer) { manager.requestAppUpdateInfo() } ?: error("Google Play doesn't answer")

    private suspend fun playOffer(context: Context, store: UpdateStore): UpdateOffer? {
        val info = playInfo(AppUpdateManagerFactory.create(context))
        val availability = info.updateAvailability()
        if (availability != UpdateAvailability.UPDATE_AVAILABLE && availability != UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) return null
        val code = info.availableVersionCode().toLong()
        val notes = store.notesFor(code)
            ?: io { Releases.fetch() }?.firstOrNull { it.code == code }?.offer()?.also(store::save)
        return (notes ?: UpdateOffer(versionNameOf(code), code))
            .copy(bytes = info.totalBytesToDownload().takeIf { it > 0 }, fromPlay = true, apkUrl = null)
    }

    /** Outside Google Play: downloads the APK here and hands it to Android's installer ([ApkInstaller.state]). */
    fun install(context: Context, offer: UpdateOffer) {
        val url = offer.apkUrl ?: return
        if (download?.isActive == true) return
        val app = context.applicationContext
        download = scope.launch { ApkInstaller.install(app, url, offer.code, offer.bytes, offer.apkSha256, offer.profile) }
    }

    /** "Later": stops a download, and isn't offered again for a week (unless a newer version comes out). */
    fun later(context: Context) {
        download?.cancel()
        offer?.let { UpdateStore(context).later(it.code, System.currentTimeMillis()) }
        offer = null
    }

    /**
     * Whether this is Google Play's build: the only one without the APK updater. Not who installed it: that can be Play
     * for the APK too, and Play may know nothing of its updates.
     */
    private fun fromPlay(context: Context): Boolean = !ApkInstaller.available(context)

    private fun PackageInfo.code(): Long =
        if (Build.VERSION.SDK_INT >= 28) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong()
}

/** Where Settings' "Check for updates" is at. */
enum class UpdateCheck {
    Idle, Checking, UpToDate, Failed;

    /** Next to the button (empty: nothing to say yet). */
    val label: String
        get() = when (this) {
            Idle -> ""
            Checking -> t("Checking…")
            UpToDate -> t("Up to date")
            Failed -> t("Couldn’t check")
        }
}

/** Settings' "Check for updates" row: [offering] while the update screen it opened is up. */
class UpdateRow(val check: UpdateCheck, val offering: Boolean = false, val onCheck: () -> Unit)

/** The row for a settings page (null on builds that don't check); what it finds shows while the page is open. */
@Composable
fun rememberUpdateRow(): UpdateRow? {
    val context = LocalContext.current
    DisposableEffect(Unit) { onDispose { AppUpdates.leftSettings() } }
    if (!AppUpdates.available(context)) return null
    return UpdateRow(AppUpdates.manual, AppUpdates.asked && AppUpdates.offer != null) { AppUpdates.checkNow(context) }
}

/**
 * Whether the update screen may open: [atTop] (not over a page), and no player since Seedy last came to the front.
 * Someone back in Seedy straight into the player ([inPlayer]: Home pressed mid-film, the TV's standby, a card from the
 * TV's Continue watching row) isn't met by the screen when they leave the player either: it waits for the next time
 * Seedy comes to the front.
 */
@Composable
fun rememberUpdateAllowed(atTop: Boolean, inPlayer: Boolean): Boolean {
    var played by remember { mutableStateOf(inPlayer) }
    LaunchedEffect(inPlayer) { if (inPlayer) played = true }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { played = inPlayer }
    return atTop && !played
}

/** What an update screen's buttons do, and where the APK's install is at. */
class UpdateActions(val install: InstallState, val onUpdate: () -> Unit, val onLater: () -> Unit, val onChanges: () -> Unit)

/**
 * The update screens' buttons (phone and TV). Update starts Google Play's own update screen, or opens Seedy's page in
 * the Play Store when that can't start (TVs); outside Play, the APK downloads and installs from the app (after Android's
 * "Install unknown apps", asked once). Later stops a download and waits a week. "See everything that changed" opens the
 * release.
 */
@Composable
fun rememberUpdateActions(offer: UpdateOffer): UpdateActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A finished update restarts the app; a cancelled one comes back to the screen as it was.
    val play = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }
    val install by ApkInstaller.state.collectAsState()
    // Back from "Install unknown apps": the download starts once Seedy may install.
    var allowing by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (allowing) {
            allowing = false
            if (context.packageManager.canRequestPackageInstalls()) AppUpdates.install(context, offer)
        }
    }
    return UpdateActions(
        install = install,
        onUpdate = {
            if (offer.fromPlay) {
                scope.launch {
                    val manager = AppUpdateManagerFactory.create(context)
                    val started = !offer.playPage && runCatching {
                        val info = AppUpdates.playInfo(manager)
                        info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) &&
                            manager.startUpdateFlowForResult(info, play, AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE))
                    }.getOrDefault(false)
                    if (!started) context.openUrl("market://details?id=${context.packageName}")
                }
            } else {
                // Android's "Install unknown apps" first: going there in the middle of an install cancels it.
                val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                if (context.packageManager.canRequestPackageInstalls()) {
                    AppUpdates.install(context, offer)
                } else if (runCatching { context.startActivity(settings) }.isSuccess) {
                    allowing = true
                } else {
                    // No such page on this device: Android's install dialog asks instead.
                    AppUpdates.install(context, offer)
                }
            }
        },
        onLater = { AppUpdates.later(context) },
        onChanges = { context.openUrl(offer.url) },
    )
}

/** About how long the download takes at about 1 MB/s, in tens of seconds or whole minutes ([wifi]: "… on Wi‑Fi"). */
fun downloadTime(bytes: Long, wifi: Boolean): String {
    val s = bytes / 1_000_000.0
    return when {
        s < 55 -> {
            val n = ((s / 10).roundToInt() * 10).coerceAtLeast(10)
            if (wifi) t("about {n} seconds on Wi‑Fi", "n" to n) else t("about {n} seconds", "n" to n)
        }
        s < 90 -> if (wifi) t("about a minute on Wi‑Fi") else t("about a minute")
        else -> {
            val n = (s / 60).roundToInt()
            if (wifi) t("about {n} minutes on Wi‑Fi", "n" to n) else t("about {n} minutes", "n" to n)
        }
    }
}

/** "18.4 MB · about 20 seconds on Wi‑Fi · from Google Play" ([wifi]: the phone's). */
fun sourceLine(offer: UpdateOffer, wifi: Boolean): String = listOfNotNull(
    offer.bytes?.let(::bytesLabel),
    offer.bytes?.let { downloadTime(it, wifi) },
    if (offer.fromPlay) t("from Google Play") else t("from GitHub"),
).joinToString(" · ")
