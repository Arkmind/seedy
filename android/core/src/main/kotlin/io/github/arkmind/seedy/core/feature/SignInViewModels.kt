package io.github.arkmind.seedy.core.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.format.Images
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.server.Servers
import io.github.arkmind.seedy.core.session.SecondStep
import io.github.arkmind.seedy.core.session.SignIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** "Add a server": servers found on this network, or an address typed in. */
class AddServerViewModel(private val core: SeedyCore) : ViewModel() {
    /** A server that answered on this network; [version] and [seedy] once it has said what it runs. */
    data class Found(val name: String, val address: String, val version: String? = null, val seedy: Boolean = false) {
        /** "192.168.1.20 · Jellyfin 12.0 · Seedy", as the server rows read. */
        val detail: String
            get() = listOfNotNull(
                address.substringAfter("://").substringBefore("/").substringBefore(":"),
                version?.split(".")?.take(2)?.joinToString(".")?.let { "Jellyfin $it" },
                "Seedy".takeIf { seedy },
            ).joinToString(" · ")
    }

    data class State(
        val found: List<Found> = emptyList(),
        val searching: Boolean = true,
        val busy: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        search()
    }

    fun search() {
        _state.update { it.copy(searching = true, found = emptyList()) }
        viewModelScope.launch {
            runCatching {
                core.servers.discover().collect { info ->
                    val address = info.address
                    if (_state.value.found.any { it.address == address }) return@collect
                    _state.update { s -> s.copy(found = s.found + Found(info.name, address)) }
                    launch {
                        val (version, seedy) = runCatching { core.servers.describe(address) }.getOrNull() ?: return@launch
                        _state.update { s -> s.copy(found = s.found.map { if (it.address == address) it.copy(version = version, seedy = seedy) else it }) }
                    }
                }
            }
            _state.update { it.copy(searching = false) }
        }
    }

    fun add(address: String) {
        if (address.isBlank() || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = core.servers.add(address)) {
                is Servers.AddResult.Added -> core.sessions.useServer(result.server)
                Servers.AddResult.NotFound -> _state.update { it.copy(error = t("No Jellyfin server answered at {address}", "address" to address.trim())) }
                is Servers.AddResult.TooOld -> _state.update {
                    it.copy(error = t("This server runs Jellyfin {version}. Seedy needs Jellyfin 12 or later.", "version" to result.version))
                }
            }
            _state.update { it.copy(busy = false) }
        }
    }
}

/** "Who's watching?": the server's public profiles and the ones signed in on this device. */
class ProfilesViewModel(private val core: SeedyCore, val server: SavedServer) : ViewModel() {
    data class Profile(
        val userId: String,
        val name: String,
        val imageUrl: String?,
        /** A saved session opens straight away; without one the person types their password (the lock badge). */
        val hasSession: Boolean,
        val account: SavedAccount?,
        /** Index into the boards' four tile colours. */
        val colour: Int,
    )

    data class State(
        val loading: Boolean = true,
        val profiles: List<Profile> = emptyList(),
        val servers: List<SavedServer> = emptyList(),
        val quickConnect: Boolean = false,
        /** The profile being opened (its saved session is being checked). */
        val opening: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val images = Images(core.sessions.apiFor(server))

    init {
        viewModelScope.launch {
            val public = core.signIn.publicUsers(server)
            val saved = server.accounts
            val ids = (public.map { it.id.toString() } + saved.map { it.userId }).distinct()
            val profiles = ids.mapIndexed { i, id ->
                val user = public.firstOrNull { it.id.toString() == id }
                val account = saved.firstOrNull { it.userId == id }
                Profile(
                    userId = id,
                    name = user?.name ?: account?.name.orEmpty(),
                    imageUrl = images.user(UUID.fromString(id), user?.primaryImageTag ?: account?.imageTag),
                    hasSession = account != null && core.sessions.tokenFor(server, account) != null,
                    account = account,
                    colour = i % 4,
                )
            }
            val servers = core.store.current().servers
            _state.update { State(loading = false, profiles = profiles, servers = servers, quickConnect = core.signIn.quickConnectEnabled(server)) }
        }
    }

    /** Opens a profile with a saved session. Returns false when it needs the password instead. */
    fun open(profile: Profile, onNeedsPassword: () -> Unit) {
        val account = profile.account
        val token = account?.let { core.sessions.tokenFor(server, it) }
        if (account == null || token == null) return onNeedsPassword()
        _state.update { it.copy(opening = profile.userId) }
        viewModelScope.launch {
            if (!core.sessions.resume(server, account, token)) onNeedsPassword()
            _state.update { it.copy(opening = null) }
        }
    }

    fun useServer(other: SavedServer) {
        viewModelScope.launch { core.sessions.useServer(other) }
    }
}

/**
 * Signing in to one profile (or a typed user name): a password, or Quick Connect from a signed-in device; then, for a
 * profile with two-step on, the second step ([SecondStepState]). [phoneFirst]: the second step starts on "Check your
 * phone" when a phone approves sign-ins (the TV, where typing a code with a remote is slow).
 */
class PasswordViewModel(private val core: SeedyCore, val server: SavedServer, userName: String?, private val phoneFirst: Boolean = false) : ViewModel(), SecondStepActions {
    data class State(
        val userName: String = "",
        val password: String = "",
        val remember: Boolean = true,
        val busy: Boolean = false,
        val error: String? = null,
        /** The Quick Connect code to approve, once asked for. */
        val code: String? = null,
        val quickConnectError: String? = null,
        /** "Forgot password?", while its sheet is open. */
        val forgot: ForgotState? = null,
        /** The password was right and two-step asks for more. */
        val second: SecondStepState? = null,
    )

    /**
     * The forgot-password sheet: [answer] is null while the server is asked; [pin] is what's typed; [reset] once the PIN
     * worked (the password field then holds it).
     */
    data class ForgotState(
        val name: String,
        val answer: SignIn.Forgot? = null,
        val pin: String = "",
        val busy: Boolean = false,
        val error: String? = null,
        val reset: Boolean = false,
    )

    private val _state = MutableStateFlow(State(userName = userName.orEmpty()))
    val state: StateFlow<State> = _state.asStateFlow()
    private var quickConnect: Job? = null
    private var step: SecondStep? = null
    private var phoneJob: Job? = null

    fun setUserName(v: String) = _state.update { it.copy(userName = v, error = null) }
    fun setPassword(v: String) = _state.update { it.copy(password = v, error = null) }
    fun setRemember(v: Boolean) = _state.update { it.copy(remember = v) }

    fun signIn() {
        val s = _state.value
        if (s.busy || s.userName.isBlank()) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val error = when (val r = core.signIn.withPassword(server, s.userName.trim(), s.password, s.remember)) {
                SignIn.Result.Success -> null
                SignIn.Result.WrongPassword -> t("Wrong user name or password")
                SignIn.Result.Unreachable -> t("Couldn’t reach {server}", "server" to server.name)
                is SignIn.Result.TwoStep -> {
                    startSecondStep(r.step)
                    null
                }
            }
            _state.update { it.copy(busy = false, error = error) }
        }
    }

    /* ── Two-step ── */

    private fun startSecondStep(step: SecondStep) {
        this.step = step
        val c = step.challenge
        val mode = when {
            phoneFirst && c.phones.isNotEmpty() -> SecondStepState.Mode.Phone
            c.app -> SecondStepState.Mode.Code
            c.phones.isNotEmpty() -> SecondStepState.Mode.Phone
            else -> SecondStepState.Mode.Recovery
        }
        _state.update { it.copy(second = SecondStepState(c.userName.ifEmpty { step.userName }, c.issuer, c.app, c.phones, c.recoveryLeft, c.canTrust, mode, trust = c.canTrust)) }
        if (mode == SecondStepState.Mode.Phone) startPhone()
    }

    private fun second(f: (SecondStepState) -> SecondStepState) = _state.update { s -> s.copy(second = s.second?.let(f)) }

    /** Back to the password (Back, "Not you?", "Back to sign in"): the second step is dropped. */
    override fun leaveSecondStep() {
        phoneJob?.cancel()
        step = null
        _state.update { it.copy(second = null, password = "") }
    }

    override fun setTrust(v: Boolean) = second { it.copy(trust = v) }

    /** The 6-digit code as typed; the 6th digit sends it. After a wrong code, the next digit starts a new one. */
    override fun setCode(v: String) {
        val s = _state.value.second ?: return
        var digits = v.filter(Char::isDigit)
        if (s.triesLeft != null && digits.length > s.code.length) digits = digits.drop(s.code.length)
        digits = digits.take(6)
        second { it.copy(code = digits, triesLeft = null, unreachable = false) }
        if (digits.length == 6) submitCode()
    }

    /** "Try again" after a wrong code: the boxes empty. */
    override fun retryCode() = second { it.copy(code = "", triesLeft = null) }

    override fun submitCode() {
        val s = _state.value.second ?: return
        val step = step ?: return
        if (s.busy || s.code.length != 6 || s.waiting(System.currentTimeMillis())) return
        second { it.copy(busy = true, unreachable = false) }
        viewModelScope.launch { settle(step.code(s.code, s.trust), clearCode = true) }
    }

    override fun setRecovery(v: String) = second { it.copy(recovery = v.uppercase().filter { c -> c.isLetterOrDigit() || c == '-' || c == ' ' }.take(14), recoveryWrong = false, unreachable = false) }

    override fun submitRecovery() {
        val s = _state.value.second ?: return
        val step = step ?: return
        if (s.busy || s.recovery.isBlank() || s.waiting(System.currentTimeMillis())) return
        second { it.copy(busy = true, unreachable = false) }
        viewModelScope.launch { settle(step.recovery(s.recovery.trim(), s.trust), clearCode = false) }
    }

    private fun settle(o: SecondStep.Outcome, clearCode: Boolean) {
        when (o) {
            SecondStep.Outcome.SignedIn -> Unit
            is SecondStep.Outcome.Wrong -> second { if (clearCode) it.copy(busy = false, triesLeft = o.triesLeft) else it.copy(busy = false, recoveryWrong = true, triesLeft = null) }
            is SecondStep.Outcome.Wait -> second { it.copy(busy = false, code = "", triesLeft = null, waitUntil = System.currentTimeMillis() + o.seconds * 1000L) }
            is SecondStep.Outcome.Denied -> stopped(o.answeredOn)
            SecondStep.Outcome.Expired -> second { it.copy(busy = false, mode = SecondStepState.Mode.Expired) }
            SecondStep.Outcome.Pending, SecondStep.Outcome.Unreachable -> second { it.copy(busy = false, unreachable = true) }
        }
    }

    private fun stopped(answeredOn: String?) {
        phoneJob?.cancel()
        second { it.copy(busy = false, mode = SecondStepState.Mode.Stopped, answeredOn = answeredOn) }
    }

    override fun useCode() {
        phoneJob?.cancel()
        second { it.copy(mode = SecondStepState.Mode.Code, code = "", triesLeft = null) }
    }

    override fun useRecovery() {
        phoneJob?.cancel()
        second { it.copy(mode = SecondStepState.Mode.Recovery, recovery = "", recoveryWrong = false) }
    }

    /** "Approve on your phone" and "Send it again": a new request (a new number) to the phones. */
    override fun usePhone() = startPhone()

    private fun startPhone() {
        val step = step ?: return
        phoneJob?.cancel()
        second { it.copy(mode = SecondStepState.Mode.Phone, number = null, phoneExpired = false, unreachable = false) }
        phoneJob = viewModelScope.launch {
            val start = try {
                step.sendToPhone()
            } catch (_: java.io.IOException) {
                second { it.copy(unreachable = true, phoneExpired = true) }
                return@launch
            }
            if (start == null) {
                second { it.copy(mode = SecondStepState.Mode.Expired) }
                return@launch
            }
            val until = io.github.arkmind.seedy.core.twostep.instantOf(start.expiresAt)?.toEpochMilli() ?: (System.currentTimeMillis() + 60_000)
            second { it.copy(number = start.number, sentTo = start.phones.ifEmpty { it.phones }, phoneUntil = until) }
            while (true) {
                kotlinx.coroutines.delay(2_000)
                val trust = _state.value.second?.trust ?: return@launch
                when (val o = step.phoneState(trust)) {
                    SecondStep.Outcome.SignedIn -> return@launch
                    is SecondStep.Outcome.Denied -> return@launch stopped(o.answeredOn)
                    SecondStep.Outcome.Expired -> {
                        second { if (step.expired()) it.copy(mode = SecondStepState.Mode.Expired) else it.copy(phoneExpired = true) }
                        return@launch
                    }
                    else -> if (System.currentTimeMillis() > until + 3_000) {
                        second { it.copy(phoneExpired = true) }
                        return@launch
                    }
                }
            }
        }
    }

    fun startQuickConnect() {
        quickConnect?.cancel()
        _state.update { it.copy(code = null, quickConnectError = null) }
        quickConnect = viewModelScope.launch {
            core.signIn.quickConnect(server, _state.value.remember).collect { step ->
                when (step) {
                    is SignIn.QuickConnect.Code -> _state.update { it.copy(code = step.code) }
                    SignIn.QuickConnect.Approved -> Unit
                    SignIn.QuickConnect.Unavailable -> _state.update { it.copy(code = null, quickConnectError = t("Quick Connect is turned off on this server")) }
                    SignIn.QuickConnect.Expired -> _state.update { it.copy(code = null, quickConnectError = t("The code expired. Ask for a new one.")) }
                }
            }
        }
    }

    /** Asks the server how this person can reset their password. */
    fun forgot() {
        val name = _state.value.userName.trim()
        if (name.isEmpty()) return _state.update { it.copy(error = t("Enter your username first.")) }
        _state.update { it.copy(forgot = ForgotState(name), error = null) }
        viewModelScope.launch {
            val answer = core.signIn.forgotPassword(server, name)
            _state.update { s -> s.copy(forgot = s.forgot?.copy(answer = answer)) }
        }
    }

    fun setPin(v: String) = _state.update { s -> s.copy(forgot = s.forgot?.copy(pin = v, error = null)) }

    fun redeemPin() {
        val f = _state.value.forgot ?: return
        val pin = f.pin.trim()
        if (f.busy || pin.isEmpty()) return
        _state.update { s -> s.copy(forgot = f.copy(busy = true, error = null)) }
        viewModelScope.launch {
            val reset = core.signIn.redeemPin(server, pin)
            _state.update { s ->
                if (reset == null) s.copy(forgot = s.forgot?.copy(busy = false, error = t("That PIN didn't work. Check it, or start again for a new one.")))
                else s.copy(forgot = s.forgot?.copy(busy = false, reset = true), password = pin)
            }
        }
    }

    fun closeForgot() = _state.update { it.copy(forgot = null) }

    fun stopQuickConnect() {
        quickConnect?.cancel()
        _state.update { it.copy(code = null) }
    }
}
