package io.github.arkmind.seedy.tv.signin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.feature.ProfilesViewModel
import io.github.arkmind.seedy.core.feature.SecondStepActions
import io.github.arkmind.seedy.core.feature.SecondStepState
import io.github.arkmind.seedy.core.feature.SecondStepState.Mode
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.tv.parts.TvButton
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.MeduMood
import io.github.arkmind.seedy.ui.components.ProfileSquare
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.TwoStepIcons
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors

/**
 * Two-step's second step on the TV (no TV board: the web's Login2FA, Login2FAPhone and Login2FAStates in the TV
 * sign-in's frame). With a phone that approves sign-ins it starts on "Check your phone": the number shows big and
 * the phone signs the TV in, nothing to type with the remote. The 6-digit code and a recovery code are a button away.
 * Back returns to the password. [now] ticks the request's time left (epoch ms).
 */
@Composable
fun TvSecondStepScreen(
    brand: String,
    server: SavedServer,
    profile: ProfilesViewModel.Profile?,
    s: SecondStepState,
    actions: SecondStepActions,
    now: Long,
) {
    BackHandler(onBack = actions::leaveSecondStep)
    val first = remember(s.mode) { FocusRequester() }
    val title = when (s.mode) {
        Mode.Phone -> t("Check your phone")
        Mode.Code -> t("Enter the 6-digit code")
        Mode.Recovery -> t("Use a recovery code")
        Mode.Stopped -> t("This sign-in was stopped")
        Mode.Expired -> t("This sign-in timed out")
    }
    Frame(
        brand, title, mascot = if (s.mode == Mode.Phone) MeduMood.Think else null,
        bottom = {
            if (s.mode != Mode.Stopped && s.mode != Mode.Expired) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.bp)) {
                    ProfileSquare(profile?.name ?: s.userName, profile?.imageUrl, profile?.colour ?: 0, size = 44.bp, radius = 12.bp, letterSize = 20.bsp)
                    SText(profile?.name ?: s.userName, size = 21.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                    SIcon(WebIcons.Check, size = 18.bp, color = SeedyColors.Ok, stroke = 3f)
                    SText(t("Password accepted"), size = 19.bsp, weight = 700, color = SeedyColors.Ok, maxLines = 1)
                    SText("· " + t("Signing in to {server}", "server" to server.name), size = 19.bsp, color = SeedyColors.Text3, maxLines = 1)
                }
            }
        },
    ) {
        Column(
            Modifier.padding(top = if (LocalTyping.current) 28.bp else 40.bp).width(1100.bp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.bp),
        ) {
            when (s.mode) {
                Mode.Phone -> Phone(s, actions, now, first)
                Mode.Code -> Code(s, actions, now, first)
                Mode.Recovery -> Recovery(s, actions, now, first)
                Mode.Stopped -> Ended(
                    t("Someone said no on {name}’s phone, so this TV stays signed out. If that was you by mistake, start again.", "name" to s.userName),
                    actions, first,
                )
                Mode.Expired -> Ended(t("It waited 10 minutes for the second step. Start again with your password."), actions, first)
            }
        }
    }
    LaunchedEffect(s.mode) { first.focusSoon() }
}

@Composable
private fun Lede(text: String) {
    SText(text, Modifier.width(1000.bp), size = 26.bsp, lineHeight = 1.5f, color = SeedyColors.TextHero, align = TextAlign.Center)
}

@Composable
private fun Problem(text: String) {
    SText(text, Modifier.width(1000.bp), size = 21.bsp, weight = 600, lineHeight = 1.45f, color = SeedyColors.Danger, align = TextAlign.Center)
}

/** The wait after too many wrong codes, or the server away. */
@Composable
private fun Problems(s: SecondStepState, now: Long) {
    s.waitUntil?.takeIf { now < it }?.let { until ->
        val left = (until - now + 999) / 1000
        Problem(t("Too many wrong codes. Try again in {time}.", "time" to "${left / 60}:${(left % 60).toString().padStart(2, '0')}"))
    }
    if (s.unreachable) Problem(t("Couldn’t reach the server"))
}

/** "Don't ask again on this device for 30 days", a tick the remote can land on. */
@Composable
private fun Trust(s: SecondStepState, actions: SecondStepActions) {
    if (!s.canTrust) return
    TvPressable({ actions.setTrust(!s.trust) }) { focused ->
        Row(
            Modifier.focusRing(focused, radius = 14.bp, gap = 4.bp, ring = 4.bp).padding(horizontal = 12.bp, vertical = 10.bp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.bp),
        ) {
            val accent = LocalAccent.current
            Box(
                Modifier.size(34.bp).clip(RoundedCornerShape(9.bp)).background(if (s.trust) accent else Color.Transparent)
                    .then(if (s.trust) Modifier else Modifier.border(3.bp, SeedyColors.Stroke, RoundedCornerShape(9.bp))),
                contentAlignment = Alignment.Center,
            ) {
                if (s.trust) SIcon(TwoStepIcons.Check, size = 24.bp, color = SeedyColors.InkInverse)
            }
            SText(t("Don’t ask again on this device for 30 days"), size = 23.bsp, color = if (focused) SeedyColors.White else SeedyColors.Text)
        }
    }
}

@Composable
private fun Phone(s: SecondStepState, actions: SecondStepActions, now: Long, first: FocusRequester) {
    val phone = s.phoneNames.joinToString(", ").ifEmpty { t("your phone") }
    Lede(t("We sent a sign-in request to Seedy on your {phone}. Open it and tap the number below. It makes sure the request came from this screen.", "phone" to phone))
    Column(
        Modifier.clip(RoundedCornerShape(36.bp)).background(SeedyColors.Row).padding(horizontal = 80.bp, vertical = 36.bp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.bp),
    ) {
        SText(t("Tap this number on your phone"), size = 22.bsp, weight = 700, color = SeedyColors.Text2)
        BasicText(
            s.number?.toString() ?: "··",
            style = BaseText.copy(
                fontFamily = FontFamily.Monospace, fontSize = 150.bsp, lineHeight = 1.em, fontWeight = FontWeight(800), letterSpacing = 0.04.em,
                color = if (s.phoneExpired) SeedyColors.Stroke else SeedyColors.White,
            ),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.bp)) {
            if (!s.phoneExpired && s.number != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.bp)) {
                    for (c in listOf(SeedyColors.Inverse, SeedyColors.Text3, SeedyColors.Stroke)) Box(Modifier.size(11.bp).clip(CircleShape).background(c))
                }
            }
            val left = s.phoneUntil?.let { (it - now) / 1000 }?.coerceAtLeast(0) ?: 60
            SText(
                when {
                    s.unreachable -> t("Couldn’t reach the server")
                    s.phoneExpired -> t("No answer in time. Send it again.")
                    s.number == null -> t("Sending…")
                    else -> t("Waiting for {phone} · {time} left", "phone" to phone, "time" to "${left / 60}:${(left % 60).toString().padStart(2, '0')}")
                },
                size = 22.bsp, color = if (s.phoneExpired || s.unreachable) SeedyColors.Danger else SeedyColors.TextHero,
            )
        }
    }
    Trust(s, actions)
    Row(horizontalArrangement = Arrangement.spacedBy(24.bp)) {
        TvButton(t("Send it again"), actions::usePhone, Modifier.focusRequester(first), primary = s.phoneExpired)
        if (s.app) TvButton(t("Use a code instead"), actions::useCode, icon = TwoStepIcons.App)
        if (s.recoveryLeft > 0) TvButton(t("Use a recovery code"), actions::useRecovery, icon = TwoStepIcons.Key)
    }
}

@Composable
private fun Code(s: SecondStepState, actions: SecondStepActions, now: Long, first: FocusRequester) {
    if (!LocalTyping.current) {
        Lede(if (s.issuer.isEmpty()) t("Open your authenticator app and type the code it shows.") else t("Open your authenticator app and type the code shown for {issuer}.", "issuer" to s.issuer))
    }
    TvField(s.code, actions::setCode, "000000", Modifier.focusRequester(first), keyboard = KeyboardType.NumberPassword, onDone = actions::submitCode)
    s.triesLeft?.let { left ->
        Problem(
            if (left == 0) t("That code didn’t work. Codes change every 30 seconds: try the one showing now.")
            else tn(
                left,
                "That code didn’t work. Codes change every 30 seconds: try the one showing now. {n} try left before a short wait.",
                "That code didn’t work. Codes change every 30 seconds: try the one showing now. {n} tries left before a short wait.",
            ),
        )
    }
    Problems(s, now)
    if (!LocalTyping.current) {
        Trust(s, actions)
        Row(horizontalArrangement = Arrangement.spacedBy(24.bp)) {
            TvButton(if (s.busy) t("Checking…") else t("Verify"), actions::submitCode, primary = true)
            if (s.phones.isNotEmpty()) TvButton(t("Approve on your phone"), actions::usePhone, icon = TwoStepIcons.Phone)
            if (s.recoveryLeft > 0) TvButton(t("Use a recovery code"), actions::useRecovery, icon = TwoStepIcons.Key)
        }
    }
}

@Composable
private fun Recovery(s: SecondStepState, actions: SecondStepActions, now: Long, first: FocusRequester) {
    if (!LocalTyping.current) Lede(t("One of the codes you saved when you turned on two-step. Each one works once."))
    TvField(s.recovery, actions::setRecovery, "XXXX-XXXX", Modifier.focusRequester(first), keyboard = KeyboardType.Ascii, onDone = actions::submitRecovery)
    if (s.recoveryWrong) Problem(t("That code didn’t work. Check it, or try another one."))
    Problems(s, now)
    if (!LocalTyping.current) {
        Trust(s, actions)
        Row(horizontalArrangement = Arrangement.spacedBy(24.bp)) {
            TvButton(if (s.busy) t("Signing in…") else t("Sign in"), actions::submitRecovery, primary = true)
            if (s.phones.isNotEmpty()) TvButton(t("Approve on your phone"), actions::usePhone, icon = TwoStepIcons.Phone)
            if (s.app) TvButton(t("Use a code instead"), actions::useCode, icon = TwoStepIcons.App)
        }
    }
}

@Composable
private fun Ended(text: String, actions: SecondStepActions, first: FocusRequester) {
    Lede(text)
    TvButton(t("Back to sign in"), actions::leaveSecondStep, Modifier.focusRequester(first), primary = true)
}
