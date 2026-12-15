package io.github.arkmind.seedy.mobile.signin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.feature.SecondStepActions
import io.github.arkmind.seedy.core.feature.SecondStepState
import io.github.arkmind.seedy.core.feature.SecondStepState.Mode
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.mobile.parts.FieldLabel
import io.github.arkmind.seedy.mobile.parts.HeaderButton
import io.github.arkmind.seedy.mobile.parts.SeedyField
import io.github.arkmind.seedy.mobile.parts.bleed
import io.github.arkmind.seedy.mobile.parts.pagePadding
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.mobile.twostep.Body
import io.github.arkmind.seedy.mobile.twostep.CodeBoxes
import io.github.arkmind.seedy.mobile.twostep.IconTile
import io.github.arkmind.seedy.mobile.twostep.Mono
import io.github.arkmind.seedy.mobile.twostep.StepButton
import io.github.arkmind.seedy.mobile.twostep.TickRow
import io.github.arkmind.seedy.mobile.twostep.clockLeft
import io.github.arkmind.seedy.ui.components.ProfileSquare
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.TwoStepIcons
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors

/**
 * Two-step's second step on the phone, after the password (boards Login2FA, Login2FAPhone and Login2FAStates, the
 * card's content as a page): the 6-digit code (it signs in once the 6th digit is in), "Check your phone" with the
 * number to tap there, or a recovery code; a wrong code with the tries left, the wait after too many, a sign-in
 * stopped on the phone, or one that waited too long. Back (and "Not you?") returns to the password. [now] ticks the
 * phone request's time left (epoch ms).
 */
@Composable
fun SecondStepScreen(
    server: SavedServer,
    profile: SignInFor?,
    s: SecondStepState,
    actions: SecondStepActions,
    now: Long,
    onNotYou: () -> Unit,
    /** The code field takes the focus (and the keyboard) when it shows. */
    autoFocus: Boolean = true,
) {
    BackHandler(onBack = actions::leaveSecondStep)
    Column(Modifier.fillMaxSize().background(SeedyColors.Bg).imePadding().padding(pagePadding(bottom = 30.dp))) {
        Row(Modifier.fillMaxWidth().bleed(8.dp), verticalAlignment = Alignment.CenterVertically) {
            HeaderButton(WebIcons.ArrowLeft, actions::leaveSecondStep, stroke = 2.2f)
            Spacer(Modifier.size(8.dp))
            SText(
                "${server.name} · ${server.address.removePrefix("http://").removePrefix("https://")}",
                Modifier.weight(1f), size = 12.sp, color = SeedyColors.Text3, maxLines = 1,
            )
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (s.mode != Mode.Stopped && s.mode != Mode.Expired) Who(profile?.name ?: s.userName, profile, onNotYou)
            when (s.mode) {
                Mode.Code -> Code(s, actions, server, now, autoFocus)
                Mode.Phone -> Phone(s, actions, now)
                Mode.Recovery -> Recovery(s, actions, server, now)
                Mode.Stopped -> Ended(
                    TwoStepIcons.Lock, SeedyColors.Danger, t("This sign-in was stopped"),
                    t("Someone said no on {name}’s phone, so this phone stays signed out. If that was you by mistake, start again.", "name" to s.userName),
                    t("{name}’s admin can see this in the activity log", "name" to s.userName), actions,
                )
                Mode.Expired -> Ended(
                    TwoStepIcons.Clock, SeedyColors.TextHero, t("This sign-in timed out"),
                    t("It waited 10 minutes for the second step. Start again with your password."), null, actions,
                )
            }
        }
    }
}

/** The profile's square, "✓ Password accepted", and "Not you?". */
@Composable
private fun Who(name: String, profile: SignInFor?, onNotYou: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProfileSquare(name, profile?.imageUrl, profile?.colour ?: 0, size = 44.dp, radius = 13.dp, letterSize = 20.sp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SText(name, size = 16.sp, weight = 800, color = SeedyColors.White, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SIcon(WebIcons.Check, size = 12.dp, color = SeedyColors.Ok, stroke = 3f)
                SText(t("Password accepted"), size = 12.sp, weight = 700, color = SeedyColors.Ok, maxLines = 1)
            }
        }
        SText(t("Not you?"), Modifier.tap(onClick = onNotYou).padding(vertical = 10.dp), size = 13.sp, weight = 700, color = SeedyColors.Text2)
    }
}

@Composable
private fun Heading(title: String, text: androidx.compose.ui.text.AnnotatedString) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SText(title, size = 26.sp, weight = 900, lineHeight = 1.15f, color = SeedyColors.White)
        BasicText(text, style = BaseText.copy(fontSize = 15.sp, lineHeight = 1.5.em, color = Body))
    }
}

private fun plain(text: String) = buildAnnotatedString { append(text) }

/** A red line with the alert icon (a wrong code, the wait, the server away). */
@Composable
private fun Problem(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SIcon(TwoStepIcons.Alert, Modifier.padding(top = 2.dp), size = 14.dp, color = SeedyColors.Danger)
        SText(text, size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Danger)
    }
}

/** What stops codes for now: a wait after too many wrong ones, or the server not answering. */
@Composable
private fun Problems(s: SecondStepState, server: SavedServer, now: Long) {
    s.waitUntil?.takeIf { now < it }?.let { until ->
        Problem(t("Too many wrong codes. Try again in {time}.", "time" to clockLeft((until - now + 999) / 1000)))
    }
    if (s.unreachable) Problem(t("Couldn’t reach {server}. Try again.", "server" to server.name))
}

@Composable
private fun Trust(s: SecondStepState, actions: SecondStepActions) {
    if (s.canTrust) TickRow(t("Don’t ask again on this device for 30 days"), s.trust, actions::setTrust)
}

@Composable
private fun Code(s: SecondStepState, actions: SecondStepActions, server: SavedServer, now: Long, autoFocus: Boolean) {
    val focus = remember { FocusRequester() }
    Heading(
        t("Enter the 6-digit code"),
        if (s.issuer.isEmpty()) plain(t("Open your authenticator app and type the code it shows."))
        else buildAnnotatedString {
            val line = t("Open your authenticator app and type the code shown for {issuer}.")
            val at = line.indexOf("{issuer}")
            if (at < 0) append(line) else {
                append(line.substring(0, at))
                withStyle(SpanStyle(color = SeedyColors.White, fontWeight = FontWeight(700))) { append(s.issuer) }
                append(line.substring(at + "{issuer}".length))
            }
        },
    )
    val wrong = s.triesLeft != null
    CodeBoxes(s.code, actions::setCode, wrong = wrong, enabled = !s.busy && !s.waiting(now), focus = focus)
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    if (wrong) {
        Problem(
            if (s.triesLeft == 0) t("That code didn’t work. Codes change every 30 seconds: try the one showing now.")
            else tn(
                s.triesLeft!!,
                "That code didn’t work. Codes change every 30 seconds: try the one showing now. {n} try left before a short wait.",
                "That code didn’t work. Codes change every 30 seconds: try the one showing now. {n} tries left before a short wait.",
            ),
        )
    }
    Problems(s, server, now)
    Trust(s, actions)
    if (wrong) {
        StepButton(t("Try again"), actions::retryCode, Modifier.fillMaxWidth())
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StepButton(if (s.busy) t("Checking…") else t("Verify"), actions::submitCode, Modifier.fillMaxWidth(), enabled = s.code.length == 6 && !s.busy && !s.waiting(now))
            SText(t("Signs in on its own once the 6th digit is in"), Modifier.fillMaxWidth(), size = 12.sp, color = SeedyColors.Text3, align = TextAlign.Center)
        }
    }
    Others(s, actions, showPhone = true, showCode = false)
}

/** "or", then the other ways in. */
@Composable
private fun Others(s: SecondStepState, actions: SecondStepActions, showPhone: Boolean, showCode: Boolean) {
    val phone = showPhone && s.phones.isNotEmpty()
    val recovery = s.mode != Mode.Recovery && s.recoveryLeft > 0
    val code = showCode && s.app
    if (!phone && !recovery && !code) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(Color(0xFF262626)))
        SText(t("or"), size = 12.sp, weight = 700, color = Color(0xFF6A6A6A))
        Box(Modifier.weight(1f).height(1.dp).background(Color(0xFF262626)))
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (phone) Option(TwoStepIcons.Phone, t("Approve on your phone"), t("Seedy on {phone} gets a request", "phone" to s.phones.joinToString(", ")), actions::usePhone)
        if (code) Option(TwoStepIcons.App, t("Use the authenticator app"), t("The 6-digit code it shows"), actions::useCode)
        if (recovery) Option(TwoStepIcons.Key, t("Use a recovery code"), tn(s.recoveryLeft, "The last one you saved", "One of the {n} you saved"), actions::useRecovery)
    }
}

/** One of the other ways in (a 38 px icon tile, a title and a line, a chevron). */
@Composable
private fun Option(icon: IconDef, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SeedyColors.Row).tap(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            SText(title, size = 15.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
            SText(sub, size = 13.sp, color = SeedyColors.Text3, maxLines = 2)
        }
        SIcon(WebIcons.ChevronRight, size = 16.dp, color = Color(0xFF6A6A6A), stroke = 2.2f)
    }
}

/** "Check your phone": the number to tap there, the time it has left, and the other ways in. */
@Composable
private fun Phone(s: SecondStepState, actions: SecondStepActions, now: Long) {
    val phone = s.phoneNames.joinToString(", ").ifEmpty { t("your phone") }
    Heading(
        t("Check your phone"),
        plain(t("We sent a sign-in request to Seedy on your {phone}. Open it and tap the number below. It makes sure the request came from this screen.", "phone" to phone)),
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(SeedyColors.Row).padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SText(t("Tap this number on your phone"), size = 13.sp, weight = 700, color = SeedyColors.Text2)
        BasicText(
            s.number?.toString() ?: "··",
            style = BaseText.copy(
                fontFamily = Mono, fontSize = 76.sp, lineHeight = 1.em, fontWeight = FontWeight(800), letterSpacing = 0.04.em,
                color = if (s.phoneExpired) SeedyColors.Stroke else SeedyColors.White,
            ),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!s.phoneExpired && s.number != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // The waiting dots: light, grey, dark (they hold still: no clock in this screen's state).
                    for (c in listOf(SeedyColors.Inverse, SeedyColors.Text3, SeedyColors.Stroke)) Box(Modifier.size(6.dp).clip(CircleShape).background(c))
                }
            }
            val left = s.phoneUntil?.let { (it - now) / 1000 }?.coerceAtLeast(0) ?: 60
            SText(
                when {
                    s.unreachable -> t("Couldn’t reach the server")
                    s.phoneExpired -> t("No answer in time. Send it again.")
                    s.number == null -> t("Sending…")
                    else -> t("Waiting for {phone} · {time} left", "phone" to phone, "time" to clockLeft(left))
                },
                size = 13.sp, color = if (s.phoneExpired || s.unreachable) SeedyColors.Danger else SeedyColors.TextHero, align = TextAlign.Center,
            )
        }
    }
    Trust(s, actions)
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        TextButton(t("Send it again"), actions::usePhone)
        when {
            s.app -> TextButton(t("Use a code instead"), actions::useCode)
            s.recoveryLeft > 0 -> TextButton(t("Use a recovery code"), actions::useRecovery)
        }
    }
}

@Composable
private fun TextButton(label: String, onClick: () -> Unit) {
    Box(Modifier.height(40.dp).tap(onClick = onClick).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        SText(label, size = 14.sp, weight = 700, color = SeedyColors.TextHero, maxLines = 1)
    }
}

/** "Use a recovery code": one of the codes saved when two-step was turned on. */
@Composable
private fun Recovery(s: SecondStepState, actions: SecondStepActions, server: SavedServer, now: Long) {
    Heading(t("Use a recovery code"), plain(t("One of the codes you saved when you turned on two-step. Each one works once.")))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(t("Recovery code"), color = SeedyColors.TextHero)
        SeedyField(s.recovery, actions::setRecovery, placeholder = "XXXX-XXXX", imeAction = ImeAction.Go, onDone = actions::submitRecovery)
        if (s.recoveryWrong) Problem(t("That code didn’t work. Check it, or try another one."))
        Problems(s, server, now)
        SText(
            if (s.recoveryLeft > 1) tn(s.recoveryLeft - 1, "{n} left after this one. Make new ones in Settings once you’re in.", "{n} left after this one. Make new ones in Settings once you’re in.")
            else t("It’s your last one. Make new ones in Settings once you’re in."),
            size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Text3,
        )
    }
    Trust(s, actions)
    StepButton(if (s.busy) t("Signing in…") else t("Sign in"), actions::submitRecovery, Modifier.fillMaxWidth(), enabled = s.recovery.isNotBlank() && !s.busy && !s.waiting(now))
    Others(s, actions, showPhone = true, showCode = true)
}

/** The sign-in is over (stopped on a phone, or it waited too long): back to the password. */
@Composable
private fun ColumnScope.Ended(icon: IconDef, tint: Color, title: String, text: String, foot: String?, actions: SecondStepActions) {
    Box(Modifier.padding(top = 24.dp).size(48.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
        SIcon(icon, size = 22.dp, color = tint)
    }
    Heading(title, plain(text))
    StepButton(t("Back to sign in"), actions::leaveSecondStep, Modifier.fillMaxWidth())
    foot?.let { SText(it, Modifier.fillMaxWidth(), size = 13.sp, color = SeedyColors.Text3, align = TextAlign.Center) }
}
