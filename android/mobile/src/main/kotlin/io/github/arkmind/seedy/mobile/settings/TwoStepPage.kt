package io.github.arkmind.seedy.mobile.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.settings.Choice
import io.github.arkmind.seedy.core.settings.SetupFlow
import io.github.arkmind.seedy.core.settings.TwoStepActions
import io.github.arkmind.seedy.core.settings.TwoStepPageState
import io.github.arkmind.seedy.core.settings.appAddedLabel
import io.github.arkmind.seedy.core.settings.appLine
import io.github.arkmind.seedy.core.settings.appName
import io.github.arkmind.seedy.core.settings.fromLabel
import io.github.arkmind.seedy.core.settings.outcomeLine
import io.github.arkmind.seedy.core.settings.passwordWarning
import io.github.arkmind.seedy.core.settings.phoneLine
import io.github.arkmind.seedy.core.settings.recentWhen
import io.github.arkmind.seedy.core.settings.sinceLabel
import io.github.arkmind.seedy.core.twostep.AuthApp
import io.github.arkmind.seedy.core.twostep.RecoveryCode
import io.github.arkmind.seedy.core.twostep.TwoStepPhone
import io.github.arkmind.seedy.core.twostep.TwoStepState
import io.github.arkmind.seedy.mobile.parts.Toast
import io.github.arkmind.seedy.mobile.parts.SeedyField
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.mobile.twostep.Body
import io.github.arkmind.seedy.mobile.twostep.CodeBoxes
import io.github.arkmind.seedy.mobile.twostep.DotLine
import io.github.arkmind.seedy.mobile.twostep.IconTile
import io.github.arkmind.seedy.mobile.twostep.Mono
import io.github.arkmind.seedy.mobile.twostep.PillButton
import io.github.arkmind.seedy.mobile.twostep.StepButton
import io.github.arkmind.seedy.mobile.twostep.StepKicker
import io.github.arkmind.seedy.mobile.twostep.Tick
import io.github.arkmind.seedy.mobile.twostep.TickRow
import io.github.arkmind.seedy.mobile.twostep.Warning
import io.github.arkmind.seedy.mobile.twostep.Well
import io.github.arkmind.seedy.mobile.twostep.WellRing
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.TwoStepIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import java.time.Clock

/**
 * Settings › Profile and sign-in › Two-step verification (board MeTwoStep, on the phone): whether it's on, the ways
 * to prove it's you (the authenticator app, the phones that approve, recovery codes), when to ask, trusted devices
 * and the recent sign-ins. Turning it on runs the setup ([SetupPage]) in its place.
 */
@Composable
fun TwoStepPage(page: TwoStepPageState, actions: TwoStepActions, nav: SettingsNav, clock: Clock = Clock.systemDefaultZone()) {
    page.setup?.let { return SetupPage(it, page.state, actions) }
    val s = page.state
    var adding by remember { mutableStateOf(false) }
    SettingsPage(
        t("Two-step verification"),
        t("After your password, a second proof that it’s really you: a code from an app, or a tap on your phone."),
        nav.back,
        overlay = {
            page.codes?.let { CodesSheet(it, page.codesNew, s, actions) }
            page.confirm?.let { ConfirmSheet(it, s, actions) }
            page.renaming?.let { RenameSheet(it, actions) }
            if (adding && s != null) AddPhoneSheet(s, actions) { adding = false }
            Toast(page.message, actions::messageShown, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        },
    ) {
        if (s == null) {
            FootNote(page.error ?: if (page.loading) t("Loading…") else "")
            return@SettingsPage
        }
        Status(s, actions, clock)
        if (s.on) {
            SectionTitle(t("Ways to prove it’s you"))
            Card(Modifier.padding(horizontal = 16.dp)) {
                AppRow(s, actions, clock)
                RowLine()
                PhonesRow(s, actions, clock, onAdd = { adding = true })
                RowLine()
                Way(TwoStepIcons.Key, t("Recovery codes"), tn(s.recoveryLeft, "{n} of {total} left, for when you have neither your phone nor the app.", "{n} of {total} left, for when you have neither your phone nor the app.", "total" to s.recoveryTotal)) {
                    PillButton(t("Show codes"), actions::showCodes)
                    PillButton(t("Make new ones"), { actions.ask("codes") }, plain = true)
                }
            }
            SectionFoot(t("Seedy asks for one of these after your password. Keep at least two, so losing a phone doesn’t lock you out."))

            SectionTitle(t("When to ask"))
            Card(Modifier.padding(horizontal = 16.dp)) {
                SegRow(
                    t("Ask for the second step on"), t("Trusted devices skip it for 30 days"),
                    listOf(Choice("new", t("New devices")), Choice("always", t("Every sign-in"))), s.mode, onChange = actions::setMode,
                )
                if (s.mode == "new") {
                    RowLine()
                    Way(
                        TwoStepIcons.Globe, t("Trusted devices"),
                        if (s.trusted.isEmpty()) t("None yet. Ticking “Don’t ask again” when signing in adds one.")
                        else tn(s.trusted.size, "{n} skips the second step: {list}.", "{n} skip the second step: {list}.", "list" to s.trusted.joinToString(", ") { it.label }),
                    ) {
                        if (s.trusted.isNotEmpty()) PillButton(t("Forget all"), { actions.ask("trusted") })
                    }
                }
            }
        }
        if (s.recent.isNotEmpty()) {
            SectionTitle(t("Recent sign-ins"))
            Card(Modifier.padding(horizontal = 16.dp)) {
                s.recent.forEachIndexed { i, r ->
                    if (i > 0) RowLine()
                    val (line, ok) = outcomeLine(r)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SIcon(TwoStepIcons.Globe, Modifier.padding(top = 1.dp), size = 18.dp, color = SeedyColors.Text2)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            SText("${r.device} · ${fromLabel(r.network, r.ip)}", size = 14.sp, weight = 700, color = SeedyColors.White)
                            Row { DotLine(line, ok) }
                        }
                        SText(recentWhen(r, clock), size = 12.sp, color = SeedyColors.Text3, maxLines = 1)
                    }
                }
            }
            passwordWarning(s, clock)?.let { w ->
                Warning(TwoStepIcons.Lock, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) { append(w) }
            }
        }
        SaveLine(page.busy)
    }
}

/** On or off, since when, and the way to change it. */
@Composable
private fun Status(s: TwoStepState, actions: TwoStepActions, clock: Clock) {
    Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp), padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconTile(
                TwoStepIcons.ShieldCheck, tint = if (s.on) SeedyColors.Ok else SeedyColors.Text2,
                bg = if (s.on) Color(0xFF1E2A22) else Color(0xFF242424), size = 44.dp, iconSize = 22.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SText(if (s.on) t("Two-step is on") else t("Two-step is off"), size = 16.sp, weight = 800, color = SeedyColors.White)
                val line = if (s.on) listOfNotNull(sinceLabel(s, clock), if (s.required) t("Your admin asks every admin account to keep it on.") else null).joinToString(" ")
                else t("Anyone with your password can sign in as you. Add a second step: a code from an app, or a tap on your phone.")
                if (line.isNotEmpty()) SText(line, size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Text2)
            }
        }
        if (!s.on || !s.required) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.End) {
                if (!s.on) StepButton(t("Turn on"), { actions.startSetup(false) }, height = 44.dp, radius = 12.dp)
                else PillButton(t("Turn off"), { actions.ask("off") }, color = SeedyColors.Danger)
            }
        }
    }
}

/** A way in: icon, name, what it is, and its buttons under. */
@Composable
private fun Way(icon: io.github.arkmind.seedy.ui.icons.IconDef, name: String, help: String, buttons: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconTile(icon, size = 38.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SText(name, size = 14.sp, weight = 700, color = SeedyColors.White)
            SText(help, size = 12.sp, lineHeight = 1.4f, color = SeedyColors.Text3)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { buttons() }
        }
    }
}

@Composable
private fun AppRow(s: TwoStepState, actions: TwoStepActions, clock: Clock) {
    if (s.severalApps) return AppsRow(s, actions, clock)
    // A server before Seedy 1.2: one app, replaced rather than added.
    if (!s.hasApp) {
        Way(TwoStepIcons.App, t("Authenticator app"), t("Not set up. Codes from any app: Aegis, 2FAS, Google Authenticator, a password manager…")) {
            PillButton(t("Add"), { actions.startSetup(true) })
        }
        return
    }
    val added = appAddedLabel(s, clock)
    Way(TwoStepIcons.App, t("Authenticator app"), listOfNotNull(added, t("Codes from any app: Aegis, 2FAS, Google Authenticator, a password manager…")).joinToString(" ")) {
        PillButton(t("Replace"), { actions.startSetup(true) })
        PillButton(t("Remove"), { actions.ask("app:") }, plain = true)
    }
}

private const val MaxApps = 10

/** "Authenticator apps", and each one (Bitwarden, Google Authenticator…) with Rename and Remove, as the phones. */
@Composable
private fun AppsRow(s: TwoStepState, actions: TwoStepActions, clock: Clock) {
    val apps = s.authApps
    Column(Modifier.fillMaxWidth().padding(bottom = if (apps.isEmpty()) 0.dp else 14.dp)) {
        Way(
            TwoStepIcons.App,
            if (apps.size > 1) t("Authenticator apps") else t("Authenticator app"),
            if (apps.isEmpty()) t("Not set up. Codes from any app: Aegis, 2FAS, Google Authenticator, a password manager…")
            else t("Codes from any app: Aegis, 2FAS, Google Authenticator, a password manager… Add one for each app you use."),
        ) {
            if (apps.size < MaxApps) PillButton(t("Add an app"), actions::addApp)
        }
        Column(Modifier.padding(start = 68.dp, end = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in apps) AppCard(a, actions, clock)
        }
    }
}

@Composable
private fun AppCard(a: AuthApp, actions: TwoStepActions, clock: Clock) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SeedyColors.Row).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SIcon(TwoStepIcons.App, size = 16.dp, color = SeedyColors.Text2)
            SText(appName(a), Modifier.weight(1f, fill = false), size = 14.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
        }
        SText(appLine(a, clock), size = 12.sp, color = SeedyColors.Text3)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillButton(t("Rename"), { actions.rename(a) })
            PillButton(t("Remove"), { actions.ask("app:" + a.id) }, plain = true)
        }
    }
}

/** Renaming an app: what it is, so the list tells them apart. */
@Composable
private fun RenameSheet(a: AuthApp, actions: TwoStepActions) {
    var name by remember(a.id) { mutableStateOf(a.name) }
    FormSheet(t("Rename this app"), t("So you can tell your apps apart: the one you scanned the code with."), { actions.rename(null) }) {
        SeedyField(name, { name = it.take(40) }, placeholder = t("Authenticator app"), onDone = { actions.renameApp(name) })
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StepButton(t("Cancel"), { actions.rename(null) }, Modifier.weight(1f), primary = false)
            StepButton(t("Save"), { actions.renameApp(name) }, Modifier.weight(1f))
        }
    }
}

/** "Approve on a phone", and each phone that does. */
@Composable
private fun PhonesRow(s: TwoStepState, actions: TwoStepActions, clock: Clock, onAdd: () -> Unit) {
    val more = s.devices.any { !it.approves }
    Column(Modifier.fillMaxWidth().padding(bottom = if (s.phones.isEmpty()) 0.dp else 14.dp)) {
        Way(TwoStepIcons.Phone, t("Approve on a phone"), t("A notification in the Seedy app. You tap the number the other screen shows.")) {
            if (more) PillButton(t("Add a phone"), onAdd)
        }
        Column(Modifier.padding(start = 68.dp, end = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in s.phones) PhoneCard(p, actions, clock)
        }
    }
}

@Composable
private fun PhoneCard(p: TwoStepPhone, actions: TwoStepActions, clock: Clock) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SeedyColors.Row).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SIcon(TwoStepIcons.Phone, size = 16.dp, color = SeedyColors.Text2)
            SText(p.name, Modifier.weight(1f, fill = false), size = 14.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
            if (p.current) DeviceTag()
        }
        SText(phoneLine(p, clock), size = 12.sp, color = SeedyColors.Text3)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillButton(t("Send a test"), { actions.test(p.id) })
            PillButton(t("Remove"), { actions.setPhone(p.id, false) }, plain = true)
        }
    }
}

/** "Add a phone": the profile's Seedy phones that don't approve yet. */
@Composable
private fun AddPhoneSheet(s: TwoStepState, actions: TwoStepActions, onClose: () -> Unit) {
    FormSheet(t("Add a phone"), t("Only phones where you’re signed in to Seedy show up here."), onClose) {
        for (d in s.devices.filter { !it.approves }) {
            PickOption(d.name, false, sub = d.app + if (d.current) " · " + t("This phone") else "") {
                actions.setPhone(d.id, true)
                onClose()
            }
        }
    }
}

/** Before something that can't be undone. */
@Composable
private fun ConfirmSheet(what: String, s: TwoStepState?, actions: TwoStepActions) {
    val appId = what.removePrefix("app:").takeIf { what.startsWith("app:") }
    val app = appId?.let { id -> s?.authApps?.firstOrNull { it.id == id } }
    val others = (s?.authApps?.size ?: 1) > 1
    val (title, text, label) = when {
        what == "off" -> Triple(t("Turn off two-step?"), t("Anyone with your password will be able to sign in as you again."), t("Turn off"))
        appId != null && (app == null || appId.isEmpty()) -> Triple(t("Remove the authenticator app?"), t("Its codes stop working. Sign-ins then ask your phone."), t("Remove"))
        appId != null && app != null -> Triple(
            t("Remove {name}?", "name" to appName(app)),
            if (others) t("Its codes stop working. Your other apps keep working.") else t("Its codes stop working. Sign-ins then ask your phone."),
            t("Remove"),
        )
        what == "codes" -> Triple(t("Make new recovery codes?"), t("The ones you saved stop working."), t("Make new ones"))
        else -> Triple(t("Forget every trusted device?"), t("Each one asks for the second step at its next sign-in."), t("Forget all"))
    }
    val go: () -> Unit = when {
        what == "off" -> actions::turnOff
        appId != null -> { { actions.removeApp(appId) } }
        what == "codes" -> actions::newCodes
        else -> actions::forgetTrusted
    }
    FormSheet(title, text, { actions.ask(null) }) {
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StepButton(t("Cancel"), { actions.ask(null) }, Modifier.weight(1f), primary = false)
            StepButton(label, go, Modifier.weight(1f), danger = what != "codes", primary = what == "codes")
        }
    }
}

/** The recovery codes, used ones crossed out, with Copy and Share. */
@Composable
private fun CodesSheet(codes: List<RecoveryCode>, fresh: Boolean, s: TwoStepState?, actions: TwoStepActions) {
    val context = LocalContext.current
    val left = codes.count { !it.used }
    FormSheet(
        t("Recovery codes"),
        if (fresh) t("Save these now: the old ones stopped working. Each one works once.")
        else tn(left, "{n} of {total} left. Each one works once.", "{n} of {total} left. Each one works once.", "total" to codes.size),
        actions::closeCodes, scroll = true,
    ) {
        CodeGrid(codes)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StepButton(t("Copy"), { copy(context, t("Recovery codes"), codesText(codes, s?.issuer)) }, Modifier.weight(1f), primary = false, height = 46.dp)
            StepButton(t("Share"), { share(context, codesText(codes, s?.issuer)) }, Modifier.weight(1f), primary = false, height = 46.dp)
        }
    }
}

@Composable
private fun CodeGrid(codes: List<RecoveryCode>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SeedyColors.Bg).border(1.dp, WellRing, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        codes.chunked(2).forEachIndexed { row, pair ->
            Row {
                pair.forEachIndexed { col, c ->
                    val n = row * 2 + col + 1
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BasicText(n.toString().padStart(2, '0'), style = BaseText.copy(fontFamily = Mono, fontSize = 15.sp, color = SeedyColors.Stroke))
                        BasicText(
                            c.code,
                            style = BaseText.copy(
                                fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight(700), letterSpacing = 0.02.em,
                                color = if (c.used) SeedyColors.Stroke else SeedyColors.White,
                                textDecoration = if (c.used) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                            ),
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun codesText(codes: List<RecoveryCode>, issuer: String?): String =
    (listOfNotNull(issuer?.takeIf { it.isNotEmpty() }?.let { t("Recovery codes for {issuer}", "issuer" to it) }) +
        codes.filter { !it.used }.map { it.code }).joinToString("\n")

private fun copy(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/* ── Turning on (board MeTwoStepSetup, on the phone) ── */

@Composable
private fun SetupPage(f: SetupFlow, s: TwoStepState?, actions: TwoStepActions) {
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    SettingsPage(
        when {
            f.add -> t("Add an authenticator app")
            f.appOnly -> t("Replace the authenticator app")
            else -> t("Turn on two-step")
        },
        when {
            f.add -> t("It gets its own key: your other apps keep working.")
            f.appOnly -> t("The old app’s codes stop working once the new one’s first code is in.")
            else -> t("Three short steps; leaving at any point keeps two-step off.")
        },
        { if (f.step > 1) actions.setupBack() else actions.closeSetup() },
        overlay = { Toast(note, { note = null }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) },
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!f.appOnly) StepKicker(f.step, t("Step {n} of 3", "n" to f.step))
            when (f.step) {
                1 -> KeyStep(f, actions, onNote = { note = it }, context = context)
                2 -> CodesStep(f, s, actions, onNote = { note = it }, context = context)
                else -> PhonesStep(f, s, actions)
            }
            f.error?.let { SText(it, size = 13.sp, weight = 600, color = SeedyColors.Danger) }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun StepTitle(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SText(title, size = 22.sp, weight = 900, lineHeight = 1.15f, color = SeedyColors.White)
        SText(text, size = 14.sp, lineHeight = 1.5f, color = Body)
    }
}

/** Step 1: the key into the authenticator app (its own button, or typed), then the first code it shows. */
@Composable
private fun KeyStep(f: SetupFlow, actions: TwoStepActions, onNote: (String) -> Unit, context: Context) {
    StepTitle(t("Add Seedy to your authenticator app"), t("Any app works: Aegis, 2FAS, Google Authenticator, or your password manager."))
    val key = f.key
    StepButton(t("Add to authenticator app"), {
        if (key != null) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, key.uri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                onNote(t("No authenticator app here takes it. Type the key in yours instead."))
            }
        }
    }, Modifier.fillMaxWidth(), enabled = key != null)
    SText(t("Or type this key"), size = 13.sp, weight = 700, color = SeedyColors.TextHero)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Well).border(1.dp, WellRing, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
            BasicText(
                key?.secret?.chunked(4)?.joinToString(" ") ?: "…",
                style = BaseText.copy(fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight(700), color = SeedyColors.White, lineHeight = 1.5.em),
            )
        }
        PillButton(t("Copy key"), {
            if (key != null) {
                copy(context, t("Key"), key.secret)
                onNote(t("Key copied"))
            }
        })
    }
    if (f.add) {
        SText(t("Name it"), Modifier.padding(top = 4.dp), size = 13.sp, weight = 700, color = SeedyColors.TextHero)
        SeedyField(f.name, actions::setSetupName, placeholder = t("Bitwarden, Google Authenticator…"), imeAction = ImeAction.Next)
    }
    SText(t("Then type the code it shows"), Modifier.padding(top = 4.dp), size = 13.sp, weight = 700, color = SeedyColors.TextHero)
    CodeBoxes(f.code, actions::setSetupCode, wrong = f.wrong, enabled = key != null && !f.confirmed)
    if (f.wrong) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SIcon(TwoStepIcons.Alert, Modifier.padding(top = 1.dp), size = 14.dp, color = SeedyColors.Danger)
            SText(t("That code didn’t work. Codes change every 30 seconds: try the one showing now."), size = 13.sp, lineHeight = 1.45f, color = SeedyColors.Danger)
        }
    }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton(t("Cancel"), actions::closeSetup, Modifier.weight(1f), primary = false)
        StepButton(if (f.busy) t("Checking…") else t("Next"), actions::setupNext, Modifier.weight(1f), enabled = f.confirmed)
    }
}

/** Step 2: the recovery codes to keep somewhere safe. */
@Composable
private fun CodesStep(f: SetupFlow, s: TwoStepState?, actions: TwoStepActions, onNote: (String) -> Unit, context: Context) {
    StepTitle(t("Save your recovery codes"), t("If you lose your phone and the app, each of these lets you in once. Seedy won’t show them again."))
    CodeGrid(f.codes)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton(t("Copy"), {
            copy(context, t("Recovery codes"), codesText(f.codes, s?.issuer ?: f.key?.issuer))
            onNote(t("Codes copied"))
        }, Modifier.weight(1f), primary = false, height = 46.dp)
        StepButton(t("Share"), { share(context, codesText(f.codes, s?.issuer ?: f.key?.issuer)) }, Modifier.weight(1f), primary = false, height = 46.dp)
    }
    TickRow(t("I’ve put them somewhere safe"), f.saved, actions::setSaved)
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton(t("Back"), actions::setupBack, Modifier.weight(1f), primary = false)
        StepButton(t("Next"), actions::setupNext, Modifier.weight(1f), enabled = f.saved)
    }
}

/** Step 3: which phones approve sign-ins, this one ticked. */
@Composable
private fun PhonesStep(f: SetupFlow, s: TwoStepState?, actions: TwoStepActions) {
    StepTitle(t("Approve on your phone too?"), t("Faster than typing a code: a notification in the Seedy app, and you tap the number the other screen shows."))
    val devices = s?.devices.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (d in devices) {
            val on = d.id in f.phones
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SeedyColors.Row).tap { actions.togglePhone(d.id) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Tick(on)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SText(d.name, size = 14.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
                        if (d.current) DeviceTag()
                    }
                    SText(d.app, size = 12.sp, color = SeedyColors.Text3)
                }
                SIcon(TwoStepIcons.Phone, size = 18.dp, color = SeedyColors.Text2)
            }
        }
    }
    SText(t("Only phones where you’re signed in to Seedy show up here."), size = 12.sp, color = SeedyColors.Text3)
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StepButton(t("Skip"), { actions.finishSetup(skip = true) }, Modifier.weight(1f), primary = false, enabled = !f.busy)
        StepButton(if (f.busy) t("Turning on…") else t("Turn on two-step"), { actions.finishSetup(skip = false) }, Modifier.weight(1.6f), enabled = !f.busy && f.phones.isNotEmpty())
    }
}
