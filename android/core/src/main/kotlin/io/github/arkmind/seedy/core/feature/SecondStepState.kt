package io.github.arkmind.seedy.core.feature

/**
 * Two-step's second step on the sign-in screen (boards Login2FA, Login2FAPhone, Login2FAStates): the code from the
 * authenticator app, "Check your phone" with the number to tap there, or a recovery code; then, when it doesn't work
 * out, "This sign-in was stopped" or "timed out".
 */
data class SecondStepState(
    val userName: String,
    /** What the authenticator app files the codes under ("Seedy · Arky’s server"). */
    val issuer: String,
    /** The authenticator app is set up. */
    val app: Boolean,
    /** The phones that approve sign-ins ("Pixel 9"). */
    val phones: List<String>,
    val recoveryLeft: Int,
    /** "Don't ask again on this device for 30 days" can be offered. */
    val canTrust: Boolean,
    val mode: Mode,
    val code: String = "",
    val recovery: String = "",
    val trust: Boolean = false,
    val busy: Boolean = false,
    /** A wrong code is showing: the tries left before a wait. */
    val triesLeft: Int? = null,
    val recoveryWrong: Boolean = false,
    /** Too many wrong codes: none are taken until then (epoch ms). */
    val waitUntil: Long? = null,
    /** The number to tap on the phone, once the request is out. */
    val number: Int? = null,
    /** The phones it went to. */
    val sentTo: List<String> = emptyList(),
    /** When the phone request runs out (epoch ms; 60 s). */
    val phoneUntil: Long? = null,
    /** The phone request ran out unanswered: "Send it again". */
    val phoneExpired: Boolean = false,
    /** The phone that said no. */
    val answeredOn: String? = null,
    /** The server didn't answer the last try. */
    val unreachable: Boolean = false,
) {
    enum class Mode { Code, Phone, Recovery, Stopped, Expired }

    fun waiting(now: Long): Boolean = waitUntil?.let { now < it } == true

    /** "Pixel 9", "Pixel 9 and iPad": the phones the request goes to. */
    val phoneNames: List<String> get() = sentTo.ifEmpty { phones }
}

/** What the second step's screens can do (phone and TV); [PasswordViewModel] does it, screenshot tests ignore it. */
interface SecondStepActions {
    fun setCode(v: String) {}
    fun retryCode() {}
    fun submitCode() {}
    fun setRecovery(v: String) {}
    fun submitRecovery() {}
    fun setTrust(v: Boolean) {}
    fun usePhone() {}
    fun useCode() {}
    fun useRecovery() {}
    fun leaveSecondStep() {}
}
