package io.github.arkmind.seedy.mobile.twostep

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.core.settings.fromLabel
import io.github.arkmind.seedy.core.twostep.Approval
import io.github.arkmind.seedy.core.twostep.Approvals
import io.github.arkmind.seedy.mobile.R
import io.github.arkmind.seedy.mobile.notify.RequestAlerts
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

/** A sign-in someone stopped here: what the "Sign-in stopped" screen says, and whose password to change. */
data class Stopped(val serverId: String, val userId: String, val device: String, val from: String)

/**
 * Sign-in requests while Seedy is behind other apps (board "Android · Sign-in request"): a high-importance
 * notification on the lock screen, "Answer" (which needs the phone unlocked) opening the approve screen and "Not me"
 * turning it down from the notification. In front, the approve screen opens by itself (SignInApprovalLayer).
 */
object SignInNotes {
    const val Channel = "signin"
    private const val Prefix = "io.github.arkmind.seedy.signin."
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Seedy is on screen (MainActivity between ON_START and ON_STOP). */
    @Volatile
    var foreground = false

    private val _focus = MutableStateFlow<String?>(null)

    /** The request a notification's Answer opened: the approve screen shows it first. */
    val focus: StateFlow<String?> = _focus.asStateFlow()

    private val _stopped = MutableStateFlow<Stopped?>(null)

    /** "Not me" from a notification, tapped afterwards: the app opens on "Sign-in stopped". */
    val stopped: StateFlow<Stopped?> = _stopped.asStateFlow()

    fun clearStopped() {
        _stopped.value = null
    }

    /** Called once by the phone's activity: new requests notify while Seedy is in the background. */
    fun start(context: Context) {
        val app = context.applicationContext
        Approvals.onNew = { a -> if (!foreground) post(app, a) }
    }

    /** The app went behind other apps with requests still waiting: they move to notifications. */
    fun backgrounded(context: Context) {
        foreground = false
        Approvals.waiting.value.forEach { post(context.applicationContext, it) }
    }

    private fun idOf(requestId: String) = ("signin:$requestId").hashCode()

    fun cancel(context: Context, a: Approval) = NotificationManagerCompat.from(context).cancel(idOf(a.request.id))

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(Channel) == null) {
            nm.createNotificationChannel(NotificationChannel(Channel, t("Sign-in requests"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = t("When a new device signs in with your password and asks this phone")
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            })
        }
    }

    /** "Chrome on Windows, at home, wants to sign in as Arky. Open to answer." */
    fun text(a: Approval): String = if (a.request.test) t("{device} sent a test. Open to answer.", "device" to a.request.device)
    else t("{device}, {from}, wants to sign in as {name}. Open to answer.", "device" to a.request.device, "from" to fromLabel(a.request.network, a.request.ip), "name" to a.request.userName)

    @android.annotation.SuppressLint("MissingPermission")
    fun post(context: Context, a: Approval) {
        if (!RequestAlerts.allowed(context) || a.expired()) return
        ensureChannel(context)
        val id = idOf(a.request.id)
        val left = a.expiresAt?.let { it.toEpochMilli() - Instant.now().toEpochMilli() } ?: 60_000L
        val answer = NotificationCompat.Action.Builder(0, t("Answer"), answerIntent(context, a, id))
            .setAuthenticationRequired(true)
            .build()
        val notMe = NotificationCompat.Action.Builder(0, t("Not me"), denyIntent(context, a, id)).build()
        val b = NotificationCompat.Builder(context, Channel)
            .setSmallIcon(R.drawable.ic_stat_seedy)
            .setColor(SeedyColors.Accent.toArgb())
            .setSubText(t("Sign-in request"))
            .setContentTitle(if (a.request.test) t("Test: is this you signing in?") else t("Is this you signing in?"))
            .setContentText(text(a))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text(a)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(answerIntent(context, a, id))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(left.coerceAtLeast(1_000L))
            .addAction(answer)
            .addAction(notMe)
        NotificationManagerCompat.from(context).notify(id, b.build())
    }

    /** "Sign-in stopped", after "Not me" on the notification: a tap opens the screen with what to do next. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun postStopped(context: Context, s: Stopped, id: Int) {
        if (!RequestAlerts.allowed(context)) return
        ensureChannel(context)
        val text = t("{device}, {from}, had your password but not your phone, so it stays out.", "device" to s.device, "from" to s.from)
        val intent = launch(context, "stopped", id).apply {
            putExtra(Prefix + "server", s.serverId)
            putExtra(Prefix + "user", s.userId)
            putExtra(Prefix + "device", s.device)
            putExtra(Prefix + "from", s.from)
        }
        val b = NotificationCompat.Builder(context, Channel)
            .setSmallIcon(R.drawable.ic_stat_seedy)
            .setColor(SeedyColors.Accent.toArgb())
            .setSubText(t("Sign-in request"))
            .setContentTitle(t("Sign-in stopped"))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + " " + t("Change your password. Someone else knows it.")))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setSilent(true)
        NotificationManagerCompat.from(context).notify(id, b.build())
    }

    private fun launch(context: Context, action: String, code: Int): Intent =
        (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data = "seedy://signin/$action/$code".toUri()
            putExtra(Prefix + "action", action)
            putExtra(Prefix + "note", code)
        }

    private fun answerIntent(context: Context, a: Approval, id: Int): PendingIntent {
        val intent = launch(context, "answer", id).apply {
            putExtra(Prefix + "server", a.serverId)
            putExtra(Prefix + "user", a.userId)
            putExtra(Prefix + "request", a.request.id)
        }
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun denyIntent(context: Context, a: Approval, id: Int): PendingIntent {
        val intent = Intent(context, SignInDenyReceiver::class.java).apply {
            data = "seedy://signin/deny/$id".toUri()
            putExtra(Prefix + "server", a.serverId)
            putExtra(Prefix + "user", a.userId)
            putExtra(Prefix + "request", a.request.id)
            putExtra(Prefix + "note", id)
        }
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** The activity was opened by one of these notifications. */
    fun take(context: Context, intent: Intent?) {
        val i = intent ?: return
        val action = i.getStringExtra(Prefix + "action") ?: return
        i.getIntExtra(Prefix + "note", 0).takeIf { it != 0 }?.let { NotificationManagerCompat.from(context).cancel(it) }
        when (action) {
            "answer" -> {
                val core = (context.applicationContext as? CoreOwner)?.core
                val server = i.getStringExtra(Prefix + "server").orEmpty()
                val user = i.getStringExtra(Prefix + "user").orEmpty()
                val request = i.getStringExtra(Prefix + "request").orEmpty()
                _focus.value = request
                // A request this run hasn't seen (Android closed Seedy meanwhile): asked for again.
                if (core != null) scope.launch { runCatching { Approvals.find(core, server, user, request) } }
            }
            "stopped" -> _stopped.value = Stopped(
                i.getStringExtra(Prefix + "server").orEmpty(),
                i.getStringExtra(Prefix + "user").orEmpty(),
                i.getStringExtra(Prefix + "device").orEmpty(),
                i.getStringExtra(Prefix + "from").orEmpty(),
            )
        }
        i.removeExtra(Prefix + "action")
    }

    /** "Not me" on the notification: the sign-in is turned down without opening Seedy. */
    internal fun deny(context: Context, core: SeedyCore, intent: Intent, done: () -> Unit) {
        val server = intent.getStringExtra(Prefix + "server").orEmpty()
        val user = intent.getStringExtra(Prefix + "user").orEmpty()
        val request = intent.getStringExtra(Prefix + "request").orEmpty()
        val id = intent.getIntExtra(Prefix + "note", idOf(request))
        NotificationManagerCompat.from(context).cancel(id)
        scope.launch {
            try {
                val lang = I18n.resolve(core.store.current().lang)
                if (lang != I18n.lang) I18n.load(context, lang)
                val a = Approvals.find(core, server, user, request) ?: return@launch
                val r = runCatching { Approvals.answer(core, a, null) }.getOrNull()
                if (r != null && !a.request.test) postStopped(context, Stopped(server, user, a.request.device, fromLabel(a.request.network, a.request.ip)), id)
            } finally {
                done()
            }
        }
    }
}

/** The notification's "Not me". */
class SignInDenyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val core = (context.applicationContext as? CoreOwner)?.core ?: return
        val pending = goAsync()
        SignInNotes.deny(context.applicationContext, core, intent) { pending.finish() }
    }
}
