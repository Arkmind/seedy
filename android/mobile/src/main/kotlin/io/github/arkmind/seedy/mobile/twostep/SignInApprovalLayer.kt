package io.github.arkmind.seedy.mobile.twostep

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.feature.SettingsViewModel
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.session.SessionState
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.settings.MyDevicesViewModel
import io.github.arkmind.seedy.core.twostep.Approval
import io.github.arkmind.seedy.core.twostep.Approvals
import io.github.arkmind.seedy.mobile.parts.Toast
import io.github.arkmind.seedy.mobile.settings.PasswordSheet
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant

/** What answering a request led to, shown until closed. */
private sealed interface Answered {
    data class Done(val a: Approval, val right: Boolean) : Answered
    data class Blocked(val stopped: Stopped) : Answered
}

/**
 * Sign-in requests in front of whatever the phone shows (the app runs the polls, see [Approvals]): the approve screen
 * for the newest waiting one (the one a notification's Answer opened first), then "Signed in", or "Sign-in stopped"
 * after a no or a wrong number. A request that runs out closes by itself.
 */
@Composable
fun SignInApprovalLayer(core: SeedyCore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val waiting by Approvals.waiting.collectAsStateWithLifecycle()
    val focus by SignInNotes.focus.collectAsStateWithLifecycle()
    val fromNote by SignInNotes.stopped.collectAsStateWithLifecycle()
    var answered by remember { mutableStateOf<Answered?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ticking = waiting.isNotEmpty()
    val now by produceState(Instant.now(), ticking) {
        while (ticking) {
            value = Instant.now()
            delay(1_000)
        }
    }
    val current = waiting.firstOrNull { it.request.id == focus && !it.expired(now) } ?: waiting.firstOrNull { !it.expired(now) }
    // Ran out on screen: it closes.
    LaunchedEffect(waiting, now) { waiting.filter { it.expired(now) }.forEach(Approvals::drop) }
    LaunchedEffect(current?.request?.id) {
        error = null
        current?.let { SignInNotes.cancel(context, it) }
    }

    val shown = answered ?: fromNote?.let { Answered.Blocked(it) }
    when {
        shown is Answered.Done -> {
            LaunchedEffect(shown) {
                if (shown.right && !shown.a.request.test) {
                    delay(4_000)
                    answered = null
                }
            }
            AnsweredScreen(shown.a, shown.right) { answered = null }
        }
        shown is Answered.Blocked -> Stopped(core, shown.stopped) {
            answered = null
            SignInNotes.clearStopped()
        }
        current != null -> ApproveScreen(
            current, now,
            busy = busy, error = error, hint = Approvals.testNumber(current),
            onPick = { n ->
                busy = true
                scope.launch {
                    answer(core, current, n, onError = { error = it }) { right ->
                        answered = when {
                            current.request.test || right -> Answered.Done(current, right)
                            else -> Answered.Blocked(Stopped(current.serverId, current.userId, current.request.device, current.from()))
                        }
                    }
                    busy = false
                }
            },
            onDeny = {
                busy = true
                scope.launch {
                    answer(core, current, null, onError = { error = it }) {
                        if (!current.request.test) answered = Answered.Blocked(Stopped(current.serverId, current.userId, current.request.device, current.from()))
                    }
                    busy = false
                }
            },
            onClose = { Approvals.drop(current) },
        )
    }
}

/** Answers on the server; [done] hears whether the number was the right one (it was approved). */
private suspend fun answer(core: SeedyCore, a: Approval, number: Int?, onError: (String) -> Unit, done: (Boolean) -> Unit) {
    val r = try {
        Approvals.answer(core, a, number)
    } catch (_: IOException) {
        return onError(t("Couldn’t reach the server. Try again."))
    } catch (_: Exception) {
        return onError(t("Couldn’t reach the server. Try again."))
    }
    // Gone meanwhile (answered on another phone, or too late): the screen just closes.
    if (r == null) return
    done(r.state == "approved")
}

/**
 * "Sign-in stopped" for the profile it was for: Change password and Sign out everywhere else are Settings' own
 * (the password sheet, and Devices' sign-out), on that profile's session.
 */
@Composable
private fun Stopped(core: SeedyCore, s: Stopped, onClose: () -> Unit) {
    val state by core.sessions.state.collectAsStateWithLifecycle()
    val session by produceState<UserSession?>(null, s, state) {
        val open = (state as? SessionState.SignedIn)?.session
        value = if (open != null && open.server.id == s.serverId && open.account.userId == s.userId) open
        else {
            val server = core.store.current().servers.firstOrNull { it.id == s.serverId }
            val account = server?.account(s.userId)
            if (server != null && account != null) runCatching { core.sessions.background(server, account) }.getOrNull() else null
        }
    }
    val overlay = remember { OverlayHost() }
    var changing by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalOverlayHost provides overlay) {
            val sess = session
            if (sess == null) {
                StoppedScreen(s.device, s.from, onClose, null, null)
            } else {
                val settings = viewModel(key = "stopped-settings-${sess.server.id}-${sess.account.userId}") { SettingsViewModel(core, sess) }
                val devices = viewModel(key = "stopped-devices-${sess.server.id}-${sess.account.userId}") { MyDevicesViewModel(sess) }
                val settingsState by settings.state.collectAsStateWithLifecycle()
                val devicesState by devices.state.collectAsStateWithLifecycle()
                StoppedScreen(
                    s.device, s.from, onClose,
                    onChangePassword = {
                        settings.resetPasswordForm()
                        changing = true
                    },
                    onSignOutOthers = devices::signOutOthers,
                    signingOut = devicesState.busy,
                )
                if (changing) PasswordSheet(settingsState, settings) { changing = false }
                Toast(
                    devicesState.message ?: if (settingsState.password.done && !changing) t("Password changed") else null,
                    { devices.messageShown(); settings.resetPasswordForm() },
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp),
                )
            }
        }
        overlay.content?.invoke()
    }
}
