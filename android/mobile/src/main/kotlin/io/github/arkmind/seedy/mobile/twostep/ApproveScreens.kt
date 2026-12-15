package io.github.arkmind.seedy.mobile.twostep

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tc
import io.github.arkmind.seedy.core.settings.fromLabel
import io.github.arkmind.seedy.core.twostep.Approval
import io.github.arkmind.seedy.core.twostep.instantOf
import io.github.arkmind.seedy.mobile.parts.HeaderButton
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.ui.components.Medu
import io.github.arkmind.seedy.ui.components.MeduMood
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.TwoStepIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import java.time.Duration
import java.time.Instant

/** The boards' top padding: 36 px, or the status bar and 12 px under it. */
@Composable
private fun topPad() = max(36.dp, WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp)

@Composable
private fun bottomPad() = max(28.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp)

/**
 * Board "Android · Approve a sign-in": who's asking (we have no map of addresses, so "From" says "At home" on the
 * server's network, else the address), the three numbers (the right one signs the other screen in, a wrong one stops
 * it), "No, it wasn't me", and the time left in the pill. A test from Settings says so in the kicker.
 */
@Composable
fun ApproveScreen(
    a: Approval,
    now: Instant,
    onPick: (Int) -> Unit,
    onDeny: () -> Unit,
    onClose: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    /** A test sent from this phone: the number its Settings page showed, now hidden under this screen. */
    hint: Int? = null,
) {
    BackHandler(onBack = onClose)
    val r = a.request
    val left = a.expiresAt?.let { Duration.between(now, it).seconds } ?: 0
    Column(Modifier.fillMaxSize().background(SeedyColors.Bg).verticalScroll(rememberScrollState()).padding(bottom = bottomPad())) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = topPad()), verticalAlignment = Alignment.CenterVertically) {
            HeaderButton(TwoStepIcons.Close, onClose, stroke = 2.2f)
            Box(Modifier.weight(1f))
            Row(
                Modifier.height(30.dp).clip(CircleShape).background(SeedyColors.Surface).padding(start = 10.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SIcon(TwoStepIcons.Clock, size = 14.dp, color = SeedyColors.TextHero)
                SText(clockLeft(left), size = 12.sp, weight = 800, color = SeedyColors.TextHero, maxLines = 1)
            }
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Medu(MeduMood.Think, 108.dp, height = 143.dp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SText(if (r.test) t("Test") else t("Sign-in request"), size = 12.sp, weight = 800, tracking = 0.08f, uppercase = true, color = SeedyColors.Text3)
                    SText(t("Is this you signing in?"), size = 26.sp, weight = 900, lineHeight = 1.1f, color = SeedyColors.White)
                }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(SeedyColors.Panel).padding(horizontal = 16.dp, vertical = 4.dp)) {
                Fact(TwoStepIcons.Globe, t("Browser"), r.device, first = true)
                Fact(TwoStepIcons.Pin, tc("From", "signin"), if (r.network == "home") t("At home") else r.ip?.takeIf { it.isNotBlank() } ?: t("Away from home"))
                Fact(TwoStepIcons.Server, t("Server"), r.server)
                Fact(TwoStepIcons.Clock, t("When"), whenLabel(instantOf(r.createdAt), now))
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SText(t("Tap the number on that screen"), size = 15.sp, weight = 800, color = SeedyColors.White)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (n in r.options) {
                        val shape = RoundedCornerShape(20.dp)
                        Box(
                            Modifier.weight(1f).height(76.dp).clip(shape).background(Well).border(1.dp, WellRing, shape).tap(enabled = !busy) { onPick(n) },
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(n.toString(), style = Numbers.copy(fontSize = 32.sp, fontWeight = FontWeight(800), color = SeedyColors.White))
                        }
                    }
                }
                SText(
                    when {
                        hint != null -> t("Sent from this phone: the right number is {number}. Nothing signs in.", "number" to hint)
                        r.test -> t("The right number shows the test worked. Nothing signs in.")
                        else -> t("The right number signs the browser in. A wrong one stops it.")
                    },
                    size = 12.sp, lineHeight = 1.45f, color = SeedyColors.Text3,
                )
                error?.let { SText(it, size = 13.sp, weight = 600, color = SeedyColors.Danger) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StepButton(t("No, it wasn’t me"), onDeny, Modifier.fillMaxWidth(), danger = true, enabled = !busy, radius = 16.dp)
                SText(
                    t("Not sure? Say no. Nothing changes on your account."),
                    Modifier.fillMaxWidth(), size = 12.sp, color = SeedyColors.Text3, align = TextAlign.Center,
                )
            }
        }
    }
}

/** One line of the request's card: icon, what, and the value on the right. */
@Composable
private fun Fact(icon: IconDef, label: String, value: String, first: Boolean = false) {
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(Color(0xFF222222), Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The board's icon sits in a 24 px line box (an inline SVG in the page's 16 px text).
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) { SIcon(icon, size = 18.dp, color = SeedyColors.Text2) }
        SText(label, Modifier.weight(1f), size = 13.sp, color = SeedyColors.Text2, maxLines = 1)
        SText(value, Modifier.widthIn(max = 220.dp), size = 14.sp, weight = 700, color = SeedyColors.White, align = TextAlign.End, maxLines = 2)
    }
}

/** "Just now", "3 min ago". */
private fun whenLabel(at: Instant?, now: Instant): String {
    val s = at?.let { Duration.between(it, now).seconds } ?: 0
    return if (s < 60) t("Just now") else t("{n} min ago", "n" to s / 60)
}

/**
 * Board "Android · Sign-in stopped", after "No, it wasn't me" or a wrong number: Medu is sad, the other device stays
 * out, and the password should change (someone knows it). [onChangePassword] and [onSignOutOthers] are Settings'
 * own forms; null hides them until the profile's session is ready.
 */
@Composable
fun StoppedScreen(
    device: String,
    from: String,
    onClose: () -> Unit,
    onChangePassword: (() -> Unit)?,
    onSignOutOthers: (() -> Unit)?,
    signingOut: Boolean = false,
) {
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(SeedyColors.Bg).verticalScroll(rememberScrollState()).padding(bottom = bottomPad())) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = topPad())) {
            Box(Modifier.weight(1f))
            HeaderButton(TwoStepIcons.Close, onClose, stroke = 2.2f)
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Medu(MeduMood.Sad, 150.dp, height = 198.dp)
            SText(t("Sign-in stopped"), size = 28.sp, weight = 900, lineHeight = 1.1f, color = SeedyColors.White, align = TextAlign.Center)
            SText(
                t("{device}, {from}, had your password but not your phone, so it stays out.", "device" to device, "from" to from),
                size = 15.sp, lineHeight = 1.55f, color = Body, align = TextAlign.Center,
            )
            Warning(TwoStepIcons.Key) {
                withStyle(SpanStyle(color = SeedyColors.White, fontWeight = FontWeight(700))) { append(t("Change your password.")) }
                append(" ")
                append(t("Someone else knows it. Your admin can see this attempt in the activity log."))
            }
            Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepButton(t("Change password"), { onChangePassword?.invoke() }, Modifier.fillMaxWidth(), enabled = onChangePassword != null)
                StepButton(
                    if (signingOut) t("Signing out…") else t("Sign out everywhere else"), { onSignOutOthers?.invoke() }, Modifier.fillMaxWidth(),
                    primary = false, enabled = onSignOutOthers != null && !signingOut,
                )
                Box(Modifier.fillMaxWidth().height(44.dp).tap(onClick = onClose), contentAlignment = Alignment.Center) {
                    SText(t("Not now"), size = 14.sp, weight = 700, color = SeedyColors.Text2)
                }
            }
        }
    }
}

/** The boards' amber note: an icon and a sentence that starts in bold. */
@Composable
fun Warning(icon: IconDef, modifier: Modifier = Modifier, text: androidx.compose.ui.text.AnnotatedString.Builder.() -> Unit) {
    val amber = SeedyColors.Pending
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(amber.copy(alpha = .08f)).border(1.dp, amber.copy(alpha = .25f), shape).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SIcon(icon, Modifier.padding(top = 1.dp), size = 18.dp, color = amber)
        BasicText(
            buildAnnotatedString(text),
            style = BaseText.copy(fontSize = 13.sp, lineHeight = 1.5.em, color = SeedyColors.Text),
        )
    }
}

/**
 * What answering did, for a moment: approved ("Signed in"), or for a test, whether the number was the right one.
 * [onDone] closes it (it also closes by itself).
 */
@Composable
fun AnsweredScreen(a: Approval, right: Boolean, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val r = a.request
    Column(Modifier.fillMaxSize().background(SeedyColors.Bg).verticalScroll(rememberScrollState()).padding(bottom = bottomPad())) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = topPad())) {
            Box(Modifier.weight(1f))
            HeaderButton(TwoStepIcons.Close, onDone, stroke = 2.2f)
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Medu(if (right) MeduMood.Yay else MeduMood.Search, 150.dp, height = 198.dp, torch = false)
            SText(
                when {
                    !r.test -> t("Signed in")
                    right -> t("Test passed")
                    else -> t("Not that one")
                },
                size = 28.sp, weight = 900, lineHeight = 1.1f, color = SeedyColors.White, align = TextAlign.Center,
            )
            SText(
                when {
                    !r.test -> t("{device} is signing in as {name}.", "device" to r.device, "name" to r.userName)
                    right -> t("That was the right number. Sign-ins from new devices come here the same way.")
                    else -> t("That wasn’t the number on the other screen. On a real sign-in, a wrong number stops it.")
                },
                size = 15.sp, lineHeight = 1.55f, color = Body, align = TextAlign.Center,
            )
            StepButton(t("Done"), onDone, Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}

/** "at home" / "from 203.0.113.9", for the request's sentences. */
fun Approval.from(): String = fromLabel(request.network, request.ip)
