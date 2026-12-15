package io.github.arkmind.seedy.core.session

import io.github.arkmind.seedy.core.data.SavedServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import io.github.arkmind.seedy.core.twostep.Challenge
import io.github.arkmind.seedy.core.twostep.ChallengeBody
import io.github.arkmind.seedy.core.twostep.PhoneStart
import io.github.arkmind.seedy.core.twostep.StepReply
import io.github.arkmind.seedy.core.twostep.TwoStepHttp
import io.github.arkmind.seedy.core.twostep.instantOf
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.model.api.AuthenticationResult
import java.io.IOException
import java.time.Instant
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.authenticationApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.ForgotPasswordAction
import org.jellyfin.sdk.model.api.ForgotPasswordDto
import org.jellyfin.sdk.model.api.ForgotPasswordPinDto
import org.jellyfin.sdk.model.api.QuickConnectDto
import org.jellyfin.sdk.model.api.UserDto

/**
 * Signing in: the server's public profiles, a password, or Quick Connect (a code approved from a device that's
 * already signed in). Jellyfin 12 reports every user as having a password, even passwordless ones, so the app never
 * guesses: a profile without a saved session always asks (an empty password is allowed), and nothing is tried on the
 * person's behalf, since failed attempts count toward the server's lockout.
 */
class SignIn(private val sessions: Sessions) {

    sealed interface Result {
        data object Success : Result
        data object WrongPassword : Result
        data object Unreachable : Result
        /** The password was right and the profile has two-step on: [step] asks for the second proof. */
        data class TwoStep(val step: SecondStep) : Result
    }

    sealed interface QuickConnect {
        data class Code(val code: String) : QuickConnect
        data object Approved : QuickConnect
        /** Quick Connect is off on this server. */
        data object Unavailable : QuickConnect
        /** The code wasn't approved in time; start again for a new one. */
        data object Expired : QuickConnect
    }

    /** The profiles the server lists on its sign-in page (empty when the admin hides them). */
    suspend fun publicUsers(server: SavedServer): List<UserDto> = withContext(Dispatchers.IO) {
        runCatching { sessions.apiFor(server).userApi.getPublicUsers().content }.getOrDefault(emptyList())
    }

    /**
     * Signs in with a password. Called over HTTP directly: a profile with two-step on answers 401 with the challenge
     * in its body (the SDK drops it). A trust token kept from an earlier sign-in ("Don't ask again on this device")
     * goes along and skips the second step while it's good.
     */
    suspend fun withPassword(server: SavedServer, userName: String, password: String, remember: Boolean): Result =
        withContext(Dispatchers.IO) {
            val deviceId = sessions.deviceIdFor(server, userName)
            val api = sessions.apiFor(server, deviceId)
            val trust = sessions.trustToken(server, userName)
            val reply = try {
                TwoStepHttp.call(
                    api, "POST", "/Users/AuthenticateByName",
                    buildJsonObject { put("Username", userName); put("Pw", password) },
                    headers = trust?.let { mapOf("X-Seedy-Trust" to it) }.orEmpty(),
                )
            } catch (_: IOException) {
                return@withContext Result.Unreachable
            }
            when {
                reply.ok -> {
                    val result = runCatching { ApiSerializer.json.decodeFromString(AuthenticationResult.serializer(), reply.body) }.getOrNull()
                        ?: return@withContext Result.Unreachable
                    sessions.completeSignIn(server, deviceId, result, remember)
                    Result.Success
                }
                reply.status == 401 && reply.twoStep -> {
                    val challenge = runCatching { reply.decode(ChallengeBody.serializer()).twoStep }.getOrNull() ?: return@withContext Result.WrongPassword
                    // The kept token didn't do: it ran out or was forgotten from Settings.
                    if (trust != null) sessions.saveTrustToken(server, userName, null)
                    Result.TwoStep(SecondStep(sessions, server, userName, deviceId, remember, challenge, api))
                }
                reply.status == 401 || reply.status == 403 -> Result.WrongPassword
                else -> Result.Unreachable
            }
        }

    suspend fun quickConnectEnabled(server: SavedServer): Boolean = withContext(Dispatchers.IO) {
        runCatching { sessions.apiFor(server).authenticationApi.getQuickConnectEnabled().content }.getOrDefault(false)
    }

    /** Emits the code to show, then signs in once someone approves it. Cancel the collection to give up. */
    fun quickConnect(server: SavedServer, remember: Boolean): Flow<QuickConnect> = flow {
        val deviceId = sessions.quickConnectDeviceId()
        val api = sessions.apiFor(server, deviceId)
        val started = try {
            api.authenticationApi.initiateQuickConnect().content
        } catch (_: ApiClientException) {
            emit(QuickConnect.Unavailable)
            return@flow
        }
        emit(QuickConnect.Code(started.code))
        while (true) {
            delay(POLL_MS)
            val state = try {
                api.authenticationApi.getQuickConnectState(started.secret).content
            } catch (e: InvalidStatusException) {
                if (e.status == 404) {
                    emit(QuickConnect.Expired)
                    return@flow
                }
                continue
            } catch (_: ApiClientException) {
                continue
            }
            if (state.authenticated) {
                val result = api.authenticationApi.authenticateWithQuickConnect(QuickConnectDto(secret = started.secret)).content
                sessions.completeSignIn(server, deviceId, result, remember)
                emit(QuickConnect.Approved)
                return@flow
            }
        }
    }.flowOn(Dispatchers.IO)

    /** What Jellyfin's "Forgot password" says to do. */
    sealed interface Forgot {
        /** Only an admin can help (or the server couldn't be asked). */
        data object AskAdmin : Forgot
        /** Resets work only from the server's own network. */
        data object InNetworkRequired : Forgot
        /** The server wrote a PIN to [file] on its disk, good until [until] (local time); redeeming it makes it the password. */
        data class Pin(val file: String?, val until: java.time.LocalDateTime?) : Forgot
    }

    suspend fun forgotPassword(server: SavedServer, userName: String): Forgot = withContext(Dispatchers.IO) {
        val r = try {
            sessions.apiFor(server).authenticationApi.forgotPassword(ForgotPasswordDto(enteredUsername = userName)).content
        } catch (_: ApiClientException) {
            return@withContext Forgot.AskAdmin
        }
        when (r.action) {
            ForgotPasswordAction.PIN_CODE -> Forgot.Pin(
                r.pinFile?.takeIf { it.isNotBlank() },
                // The SDK gives server times in this device's zone already.
                r.pinExpirationDate,
            )
            ForgotPasswordAction.IN_NETWORK_REQUIRED -> Forgot.InNetworkRequired
            else -> Forgot.AskAdmin
        }
    }

    /** The profiles whose password became [pin], or null when the PIN didn't work (wrong or expired). */
    suspend fun redeemPin(server: SavedServer, pin: String): List<String>? = withContext(Dispatchers.IO) {
        try {
            sessions.apiFor(server).authenticationApi.forgotPasswordPin(ForgotPasswordPinDto(pin = pin)).content.takeIf { it.success }?.usersReset.orEmpty()
        } catch (_: ApiClientException) {
            null
        }
    }

    private companion object {
        const val POLL_MS = 3_000L
    }
}

/**
 * A password sign-in waiting for its second step (boards Login2FA, Login2FAPhone, Login2FAStates): the code from the
 * authenticator app, a recovery code, or a tap on one of the person's phones. Each answer goes with this device's own
 * Authorization header (the server ties the challenge to the device id); the session opens once one works.
 */
class SecondStep internal constructor(
    private val sessions: Sessions,
    val server: SavedServer,
    val userName: String,
    private val deviceId: String,
    private val remember: Boolean,
    val challenge: Challenge,
    private val api: ApiClient,
) {
    sealed interface Outcome {
        /** Signed in: the session is opening. */
        data object SignedIn : Outcome
        /** Not the code: [triesLeft] before a wait. */
        data class Wrong(val triesLeft: Int) : Outcome
        /** Too many wrong codes: codes work again in [seconds]. */
        data class Wait(val seconds: Int) : Outcome
        /** Someone said no on a phone (or tapped a wrong number): this sign-in is over. */
        data class Denied(val answeredOn: String?) : Outcome
        /** The sign-in (or the phone request) ran out of time. */
        data object Expired : Outcome
        /** The phone hasn't answered yet. */
        data object Pending : Outcome
        data object Unreachable : Outcome
    }

    /** When the whole sign-in stops waiting (10 minutes after the password). */
    val expiresAt: Instant? = instantOf(challenge.expiresAt)

    fun expired(now: Instant = Instant.now()): Boolean = expiresAt?.let { now.isAfter(it) } == true

    suspend fun code(code: String, trust: Boolean): Outcome = answer("/Seedy/TwoStep/Code", code, trust)

    suspend fun recovery(code: String, trust: Boolean): Outcome = answer("/Seedy/TwoStep/Recovery", code, trust)

    /** Sends (or sends again) a request to the phones: the number to show. Null: the sign-in is over (or no phone approves). */
    suspend fun sendToPhone(): PhoneStart? = withContext(Dispatchers.IO) {
        val r = TwoStepHttp.call(api, "POST", "/Seedy/TwoStep/Phone", buildJsonObject { put("challenge", challenge.challenge) })
        if (r.ok) runCatching { r.decode(PhoneStart.serializer()) }.getOrNull() else null
    }

    /** Where the phone request stands; signs in once a phone approved it. */
    suspend fun phoneState(trust: Boolean): Outcome = post("/Seedy/TwoStep/Phone/State", buildJsonObject {
        put("challenge", challenge.challenge)
        put("trust", trust)
    })

    private suspend fun answer(path: String, code: String, trust: Boolean): Outcome = post(path, buildJsonObject {
        put("challenge", challenge.challenge)
        put("code", code)
        put("trust", trust)
    })

    private suspend fun post(path: String, body: kotlinx.serialization.json.JsonObject): Outcome = withContext(Dispatchers.IO) {
        val r = try {
            TwoStepHttp.call(api, "POST", path, body)
        } catch (_: IOException) {
            return@withContext Outcome.Unreachable
        }
        val reply = runCatching { r.decode(StepReply.serializer()) }.getOrNull() ?: StepReply()
        when {
            r.ok && reply.state == "pending" -> Outcome.Pending
            r.ok -> {
                val auth = reply.auth?.let { runCatching { ApiSerializer.json.decodeFromJsonElement(AuthenticationResult.serializer(), it) }.getOrNull() }
                    ?: return@withContext Outcome.Unreachable
                reply.trustToken?.let { sessions.saveTrustToken(server, userName, it) }
                sessions.completeSignIn(server, deviceId, auth, remember)
                Outcome.SignedIn
            }
            r.status == 400 -> Outcome.Wrong(reply.triesLeft ?: 0)
            r.status == 429 -> Outcome.Wait(reply.retryAfter ?: 60)
            r.status == 403 -> Outcome.Denied(reply.answeredOn)
            r.status == 404 -> Outcome.Expired
            else -> Outcome.Unreachable
        }
    }
}
