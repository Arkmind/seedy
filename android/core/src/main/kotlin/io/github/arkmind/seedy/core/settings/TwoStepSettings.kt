package io.github.arkmind.seedy.core.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.admin.dayDiff
import io.github.arkmind.seedy.core.admin.hhmm
import io.github.arkmind.seedy.core.admin.shortDate
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.twostep.Approvals
import io.github.arkmind.seedy.core.twostep.AuthApp
import io.github.arkmind.seedy.core.twostep.RecentSignIn
import io.github.arkmind.seedy.core.twostep.RecoveryCode
import io.github.arkmind.seedy.core.twostep.SetupKey
import io.github.arkmind.seedy.core.twostep.TwoStepApi
import io.github.arkmind.seedy.core.twostep.TwoStepPhone
import io.github.arkmind.seedy.core.twostep.TwoStepState
import io.github.arkmind.seedy.core.twostep.instantOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock

/** Settings › Profile and sign-in › Two-step verification (board MeTwoStep, adapted to the phone). */
data class TwoStepPageState(
    val state: TwoStepState? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val busy: Boolean = false,
    /** A short note over the page's foot ("Sent. Tap 47 on Pixel 9."). */
    val message: String? = null,
    /** The recovery codes sheet, while it's open. */
    val codes: List<RecoveryCode>? = null,
    /** The codes in the sheet are new (the old ones stopped working). */
    val codesNew: Boolean = false,
    /** Turning two-step on (or adding or replacing an app), while it runs. */
    val setup: SetupFlow? = null,
    /** A question before something that can't be undone: "off", "app:<id>", "codes", "trusted". */
    val confirm: String? = null,
    /** The app being renamed. */
    val renaming: AuthApp? = null,
)

/**
 * Turning two-step on from the phone (board MeTwoStepSetup, adapted: no QR code to scan on the same phone): 1, the
 * key goes into the authenticator app (its button, or typed) and its first code comes back; 2, the recovery codes to
 * save; 3, which phones approve sign-ins (this one ticked). [appOnly] is another authenticator app: step 1 only, the app
 * joining the others ([add], with its [name]) or, on a server before Seedy 1.2, taking the place of the one there is.
 */
data class SetupFlow(
    val appOnly: Boolean,
    val add: Boolean = false,
    val name: String = "",
    val step: Int = 1,
    val key: SetupKey? = null,
    val code: String = "",
    val wrong: Boolean = false,
    val busy: Boolean = false,
    /** The code was right: step 1 is done. */
    val confirmed: Boolean = false,
    val codes: List<RecoveryCode> = emptyList(),
    val saved: Boolean = false,
    val phones: Set<String> = emptySet(),
    val error: String? = null,
)

interface TwoStepActions {
    fun reload() {}
    fun startSetup(appOnly: Boolean) {}
    /** "Add an app": another one next to the ones there are. */
    fun addApp() {}
    fun setSetupName(name: String) {}
    fun setSetupCode(code: String) {}
    fun setupBack() {}
    fun setupNext() {}
    fun setSaved(saved: Boolean) {}
    fun togglePhone(id: String) {}
    fun finishSetup(skip: Boolean) {}
    fun closeSetup() {}
    fun ask(what: String?) {}
    fun turnOff() {}
    fun removeApp(id: String) {}
    fun rename(app: AuthApp?) {}
    fun renameApp(name: String) {}
    fun setPhone(id: String, on: Boolean) {}
    fun test(id: String) {}
    fun showCodes() {}
    fun newCodes() {}
    fun closeCodes() {}
    fun setMode(mode: String) {}
    fun forgetTrusted() {}
    fun messageShown() {}
}

/** Two-step settings changed on its page: Profile and sign-in's rows read them again. */
object TwoStepChanges {
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    fun changed() = _version.update { it + 1 }
}

class TwoStepViewModel(private val core: SeedyCore, private val session: UserSession) : ViewModel(), TwoStepActions {
    private val _state = MutableStateFlow(TwoStepPageState())
    val state: StateFlow<TwoStepPageState> = _state.asStateFlow()
    private val api = TwoStepApi(session.api)

    init {
        reload()
    }

    override fun reload() {
        viewModelScope.launch {
            val st = io { api.state() }
            _state.update { it.copy(loading = false, state = st.getOrNull() ?: it.state, error = if (st.isFailure) t("Couldn’t load two-step verification. Check your connection and try again.") else null) }
            TwoStepChanges.changed()
        }
    }

    private suspend fun <T> io(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun note(text: String) = _state.update { it.copy(message = text) }

    private fun failed() = note(t("Couldn’t save. Check your connection and try again."))

    /** Does [block] with the page busy, then reads the settings again. */
    private fun act(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, confirm = null) }
        viewModelScope.launch {
            io { block() }.onFailure { failed() }
            io { api.state() }.getOrNull()?.let { st -> _state.update { it.copy(state = st) } }
            _state.update { it.copy(busy = false) }
            TwoStepChanges.changed()
            Approvals.refresh(core)
        }
    }

    /* ── Turning on ── */

    override fun startSetup(appOnly: Boolean) = begin(SetupFlow(appOnly))

    override fun addApp() = begin(SetupFlow(appOnly = true, add = true))

    private fun begin(flow: SetupFlow) {
        val here = _state.value.state?.devices?.filter { it.current || it.approves }?.map { it.id }?.toSet().orEmpty()
        _state.update { it.copy(setup = flow.copy(busy = true, phones = here)) }
        viewModelScope.launch {
            io { api.setup(flow.appOnly, add = flow.add) }
                .onSuccess { key -> setup { it.copy(key = key, busy = false) } }
                .onFailure { setup { it.copy(busy = false, error = t("Couldn’t start. Check your connection and try again.")) } }
        }
    }

    private fun setup(f: (SetupFlow) -> SetupFlow) = _state.update { s -> s.copy(setup = s.setup?.let(f)) }

    override fun setSetupName(name: String) = setup { it.copy(name = name.take(40)) }

    override fun setSetupCode(code: String) {
        val f = _state.value.setup ?: return
        if (f.confirmed) return
        var digits = code.filter(Char::isDigit)
        if (f.wrong && digits.length > f.code.length) digits = digits.drop(f.code.length)
        digits = digits.take(6)
        setup { it.copy(code = digits, wrong = false, error = null) }
        if (digits.length == 6) confirmCode()
    }

    private fun confirmCode() {
        val f = _state.value.setup ?: return
        val key = f.key ?: return
        if (f.busy) return
        setup { it.copy(busy = true) }
        viewModelScope.launch {
            val r = io { api.confirm(key.id, f.code, if (f.add) f.name.trim() else null) }
            val codes = r.getOrNull()
            when {
                r.isFailure -> setup { it.copy(busy = false, error = t("Couldn’t check the code. Check your connection and try again.")) }
                codes == null -> setup { it.copy(busy = false, wrong = true) }
                f.appOnly -> {
                    _state.update { it.copy(setup = null) }
                    note(if (f.add) t("{name} added", "name" to f.name.trim().ifEmpty { t("Authenticator app") }) else t("The new app is in place. The old one’s codes stopped working."))
                    reload()
                }
                else -> setup { it.copy(busy = false, confirmed = true, codes = codes, step = 2) }
            }
        }
    }

    override fun setupBack() = setup { if (it.step > 1) it.copy(step = it.step - 1) else it }

    override fun setupNext() = setup {
        when {
            it.step == 1 && it.confirmed -> it.copy(step = 2)
            it.step == 2 && it.saved -> it.copy(step = 3)
            else -> it
        }
    }

    override fun setSaved(saved: Boolean) = setup { it.copy(saved = saved) }

    override fun togglePhone(id: String) = setup { it.copy(phones = if (id in it.phones) it.phones - id else it.phones + id) }

    /** "Turn on two-step" (or "Skip": no phone approves). This phone then skips the second step for 30 days. */
    override fun finishSetup(skip: Boolean) {
        val f = _state.value.setup ?: return
        val key = f.key ?: return
        if (f.busy) return
        setup { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val r = io { api.turnOn(key.id, if (skip) emptyList() else f.phones.toList()) }
            val st = r.getOrNull()
            if (st == null) {
                setup { it.copy(busy = false, error = t("Couldn’t turn it on. Check your connection and try again.")) }
                return@launch
            }
            // As the web's "This browser stays signed in": the trust token for this phone's next password sign-in.
            if (st.mode == "new" && session.account.deviceId == core.sessions.deviceIdFor(session.server, session.account.name)) {
                io { api.trustThis() }.getOrNull()?.let { core.sessions.saveTrustToken(session.server, session.account.name, it) }
            }
            _state.update { it.copy(setup = null, state = st) }
            TwoStepChanges.changed()
            note(t("Two-step is on. This phone stays signed in; others will ask."))
            Approvals.refresh(core)
        }
    }

    override fun closeSetup() = _state.update { it.copy(setup = null) }

    /* ── The rest of the page ── */

    override fun ask(what: String?) = _state.update { it.copy(confirm = what) }

    override fun turnOff() = act {
        if (!api.turnOff()) note(t("Your admin asks admin accounts to keep two-step on."))
        else note(t("Two-step is off"))
    }

    override fun removeApp(id: String) = act {
        if (!api.removeApp(id)) note(t("The app is your last way in. Add another app or let a phone approve sign-ins first."))
    }

    override fun rename(app: AuthApp?) = _state.update { it.copy(renaming = app) }

    override fun renameApp(name: String) {
        val app = _state.value.renaming ?: return
        _state.update { it.copy(renaming = null) }
        act { api.renameApp(app.id, name.trim()) }
    }

    override fun setPhone(id: String, on: Boolean) = act {
        if (!api.setPhone(id, on)) note(t("Keep one way in: add the authenticator app or another phone first."))
    }

    override fun test(id: String) {
        val phone = _state.value.state?.phones?.firstOrNull { it.id == id }
        viewModelScope.launch {
            io { api.testPhone(id) }
                .onSuccess { r ->
                    if (r == null) return@onSuccess failed()
                    if (phone?.current == true) Approvals.testSent(session.server.id, session.account.userId, r.number)
                    note(t("Sent. Tap {number} on {phone}.", "number" to r.number, "phone" to phone?.name.orEmpty()))
                }
                .onFailure { failed() }
        }
    }

    override fun showCodes() {
        viewModelScope.launch {
            io { api.codes() }.onSuccess { c -> _state.update { it.copy(codes = c, codesNew = false) } }.onFailure { failed() }
        }
    }

    override fun newCodes() {
        _state.update { it.copy(confirm = null, busy = true) }
        viewModelScope.launch {
            io { api.newCodes() }.onSuccess { c -> _state.update { it.copy(codes = c, codesNew = true) } }.onFailure { failed() }
            io { api.state() }.getOrNull()?.let { st -> _state.update { it.copy(state = st) } }
            _state.update { it.copy(busy = false) }
        }
    }

    override fun closeCodes() = _state.update { it.copy(codes = null, codesNew = false) }

    override fun setMode(mode: String) {
        val before = _state.value.state ?: return
        if (before.mode == mode) return
        _state.update { it.copy(state = before.copy(mode = mode)) }
        viewModelScope.launch {
            io { api.setMode(mode) }.onFailure { _state.update { it.copy(state = before) }; failed() }.onSuccess { TwoStepChanges.changed() }
        }
    }

    override fun forgetTrusted() = act {
        api.forgetTrusted()
        core.sessions.saveTrustToken(session.server, session.account.name, null)
        note(t("Every device asks for the second step again."))
    }

    override fun messageShown() = _state.update { it.copy(message = null) }
}

/* ── What the rows say ── */

/** "at home", or the address the sign-in came from (Seedy has no map of addresses). */
fun fromLabel(network: String?, ip: String?): String = when {
    network == "home" -> t("at home")
    !ip.isNullOrBlank() -> t("from {ip}", "ip" to ip)
    else -> t("away from home")
}

/** "Authenticator app, this phone, 8 recovery codes": what proves it's the person (Settings › Profile's row). */
fun waysSummary(s: TwoStepState): String {
    if (!s.on) return t("Off · add a code or a tap on your phone after your password")
    val parts = buildList {
        val apps = s.authApps.size
        if (apps == 1) add(t("Authenticator app")) else if (apps > 1) add(tn(apps, "{n} authenticator app", "{n} authenticator apps"))
        if (s.phones.any { it.current }) add(t("this phone"))
        val others = s.phones.filter { !it.current }
        if (others.size == 1) add(others[0].name) else if (others.size > 1) add(tn(others.size, "{n} phone", "{n} phones"))
        add(tn(s.recoveryLeft, "{n} recovery code", "{n} recovery codes"))
    }
    return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
}

/** "Seedy for Android · last used today, 15:37". */
fun phoneLine(p: TwoStepPhone, clock: Clock = Clock.systemDefaultZone()): String {
    val at = instantOf(p.lastUsedAt) ?: return p.app
    val days = dayDiff(at, clock)
    val used = when (days) {
        0L -> t("last used today, {time}", "time" to hhmm(at, clock))
        1L -> t("last used yesterday, {time}", "time" to hhmm(at, clock))
        else -> t("last used {date}", "date" to shortDate(at, clock))
    }
    return listOf(p.app, used).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** A recent sign-in's second line, and whether it went through. */
fun outcomeLine(r: RecentSignIn): Pair<String, Boolean> = when (r.outcome) {
    "phone" -> (if (r.via.isNullOrEmpty()) t("Approved on a phone") else t("Approved on {phone}", "phone" to r.via)) to true
    "app" -> (if (r.via.isNullOrEmpty()) t("Code from the authenticator app") else t("Code from {app}", "app" to r.via)) to true
    "recovery" -> t("Recovery code") to true
    "denied" -> (if (r.via.isNullOrEmpty()) t("Turned down on a phone, password was right") else t("Turned down on {phone}, password was right", "phone" to r.via)) to false
    "wrong" -> t("Wrong codes, password was right") to false
    else -> r.outcome to true
}

/** "Today, 15:37", "Yesterday", "12 Dec". */
fun recentWhen(r: RecentSignIn, clock: Clock = Clock.systemDefaultZone()): String {
    val at = instantOf(r.at) ?: return ""
    return when (dayDiff(at, clock)) {
        0L -> t("Today, {time}", "time" to hhmm(at, clock))
        1L -> t("Yesterday")
        else -> shortDate(at, clock)
    }
}

/**
 * Under the recent sign-ins: someone had the password (a sign-in turned down or with wrong codes). Whether the password
 * changed since says what to do.
 */
fun passwordWarning(s: TwoStepState, clock: Clock = Clock.systemDefaultZone()): String? {
    val bad = s.recent.filter { it.outcome == "denied" || it.outcome == "wrong" }.maxByOrNull { instantOf(it.at) ?: java.time.Instant.MIN } ?: return null
    val at = instantOf(bad.at) ?: return null
    val changed = instantOf(s.passwordChangedAt)
    val date = shortDate(at, clock)
    val who = fromLabel(bad.network, bad.ip)
    return if (changed != null && changed.isAfter(at)) t("Someone {from} had your password on {date}. You changed it since, good.", "from" to who, "date" to date)
    else t("Someone {from} had your password on {date}. Change it: they know it.", "from" to who, "date" to date)
}

/** "Since 2 Dec", for the status card. */
fun sinceLabel(s: TwoStepState, clock: Clock = Clock.systemDefaultZone()): String? = instantOf(s.since)?.let { t("Since {date}.", "date" to shortDate(it, clock)) }

/** "Added 2 Dec.". */
fun appAddedLabel(s: TwoStepState, clock: Clock = Clock.systemDefaultZone()): String? = instantOf(s.appAddedAt)?.let { t("Added {date}.", "date" to shortDate(it, clock)) }

/** What to call an app: its name, else "Authenticator app". */
fun appName(a: AuthApp): String = a.name.ifEmpty { t("Authenticator app") }

/** "Added 2 Dec · last used today, 15:37". */
fun appLine(a: AuthApp, clock: Clock = Clock.systemDefaultZone()): String {
    val added = instantOf(a.addedAt)?.let { t("Added {date}", "date" to shortDate(it, clock)) }
    val used = instantOf(a.lastUsedAt)?.let { at ->
        when (dayDiff(at, clock)) {
            0L -> t("last used today, {time}", "time" to hhmm(at, clock))
            1L -> t("last used yesterday, {time}", "time" to hhmm(at, clock))
            else -> t("last used {date}", "date" to shortDate(at, clock))
        }
    }
    return listOfNotNull(added, used).joinToString(" · ")
}
