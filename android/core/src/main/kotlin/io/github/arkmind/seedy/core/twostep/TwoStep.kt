package io.github.arkmind.seedy.core.twostep

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * Two-step verification (the plugin's /Seedy/TwoStep and /Seedy/Me/TwoStep): after the password, a code from an
 * authenticator app, a tap on a phone signed in to Seedy, or a recovery code. The calls go through their own HTTP
 * client: the sign-in's answers carry bodies on 4xx (which the Jellyfin SDK drops), and the phone's long poll waits
 * longer than the SDK's socket timeout (and mustn't count as the server not answering, see ServerReach).
 */

/** A sign-in waiting for its second step (the body of AuthenticateByName's 401). */
@Serializable
data class Challenge(
    val challenge: String,
    val userId: String = "",
    val userName: String = "",
    val imageTag: String? = null,
    /** An authenticator app is set up: the 6-digit code works. */
    val app: Boolean = false,
    /** The phones a request goes to ("Pixel 9"); empty: none approve sign-ins. */
    val phones: List<String> = emptyList(),
    val recoveryLeft: Int = 0,
    /** The profile asks on new devices only, so this one can skip it for 30 days. */
    val canTrust: Boolean = false,
    /** What authenticator apps file the codes under ("Seedy · Arky’s server"). */
    val issuer: String = "",
    val expiresAt: String? = null,
)

@Serializable
internal data class ChallengeBody(val twoStep: Challenge? = null)

/** How a second step went: ok (with Jellyfin's sign-in, PascalCase), wrong, wait, denied, expired or pending. */
@Serializable
data class StepReply(
    val state: String = "",
    val auth: JsonElement? = null,
    val trustToken: String? = null,
    val triesLeft: Int? = null,
    val retryAfter: Int? = null,
    val recoveryLeft: Int? = null,
    val answeredOn: String? = null,
)

/** A request sent to the person's phones: the number this screen shows, for 60 seconds. */
@Serializable
data class PhoneStart(val number: Int, val phones: List<String> = emptyList(), val expiresAt: String? = null)

/** A sign-in request, as the phone answering it sees it. */
@Serializable
data class SignInRequest(
    val id: String,
    /** "Chrome on Windows". */
    val device: String = "",
    val ip: String? = null,
    /** "home" or "away". */
    val network: String? = null,
    val server: String = "",
    val userName: String = "",
    /** The three numbers to pick from; the screen signing in shows one of them. */
    val options: List<Int> = emptyList(),
    val createdAt: String? = null,
    val expiresAt: String? = null,
    /** Sent from Settings › Send a test: nothing signs in either way. */
    val test: Boolean = false,
    /** pending, approved or denied. */
    val state: String = "pending",
)

/** Settings › Two-step verification. */
@Serializable
data class TwoStepState(
    val on: Boolean = false,
    val since: String? = null,
    /** "new" (new devices only) or "always" (every sign-in). */
    val mode: String = "new",
    /** The admin asks admins to keep it on (this profile is one): it can't be turned off. */
    val required: Boolean = false,
    val hasApp: Boolean = false,
    val appAddedAt: String? = null,
    /** The authenticator apps, oldest first; null from a server before Seedy 1.2 (one app at most, from [hasApp]). */
    val apps: List<AuthApp>? = null,
    /** The phones that approve sign-ins. */
    val phones: List<TwoStepPhone> = emptyList(),
    /** Every Seedy phone the profile is signed in on, approving or not. */
    val devices: List<TwoStepPhone> = emptyList(),
    val recoveryLeft: Int = 0,
    val recoveryTotal: Int = 0,
    val trusted: List<TrustedDevice> = emptyList(),
    val recent: List<RecentSignIn> = emptyList(),
    val passwordChangedAt: String? = null,
    val issuer: String = "",
) {
    /** This phone approves sign-ins. */
    val approvesHere: Boolean get() = phones.any { it.current }

    /** The server keeps several named apps (Seedy 1.2 and later); before, one app with Replace. */
    val severalApps: Boolean get() = apps != null

    /** The authenticator apps; from an older server, its one app (no id). */
    val authApps: List<AuthApp> get() = apps ?: if (hasApp) listOf(AuthApp("", "", appAddedAt)) else emptyList()
}

/** One authenticator app (Bitwarden, Google Authenticator…); an empty name shows as "Authenticator app". */
@Serializable
data class AuthApp(val id: String, val name: String = "", val addedAt: String? = null, val lastUsedAt: String? = null)

@Serializable
data class TwoStepPhone(
    val id: String,
    val name: String = "",
    val app: String = "",
    val lastUsedAt: String? = null,
    val approves: Boolean = false,
    val current: Boolean = false,
)

@Serializable
data class TrustedDevice(val id: String, val label: String = "", val lastUsedAt: String? = null, val expiresAt: String? = null, val current: Boolean = false)

@Serializable
data class RecentSignIn(
    val at: String? = null,
    val device: String = "",
    val ip: String? = null,
    val network: String? = null,
    /** phone, app, recovery, denied or wrong. */
    val outcome: String = "",
    /** The phone, for phone and denied. */
    val via: String? = null,
)

/** A new authenticator secret: [uri] is the otpauth:// address the web shows as a QR code. */
@Serializable
data class SetupKey(val id: String, val secret: String, val uri: String, val issuer: String = "")

@Serializable
data class RecoveryCode(val code: String, val used: Boolean = false)

@Serializable
internal data class RecoveryCodes(val codes: List<RecoveryCode> = emptyList())

/** The server answered [status] where something else was expected. */
class TwoStepError(val status: Int) : IOException("HTTP $status")

/** A .NET time ("2026-12-15T15:37:00.1234567Z"; one without a zone is UTC). */
fun instantOf(s: String?): Instant? = s?.takeIf { it.isNotBlank() }?.let {
    runCatching { Instant.parse(if (it.endsWith("Z") || Regex("[+-]\\d\\d:\\d\\d$").containsMatchIn(it)) it else it + "Z") }.getOrNull()
}

/** The calls, with the Authorization header the Jellyfin SDK would send for [api] (its device id, its token if any). */
internal object TwoStepHttp {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .build()

    class Reply(val status: Int, val body: String, val twoStep: Boolean) {
        val ok: Boolean get() = status in 200..299

        fun <T> decode(serializer: KSerializer<T>): T = json.decodeFromString(serializer, body)
    }

    fun authorization(api: ApiClient): String = AuthorizationHeaderBuilder.buildHeader(
        clientName = api.clientInfo.name,
        clientVersion = api.clientInfo.version,
        deviceId = api.deviceInfo.id,
        deviceName = api.deviceInfo.name,
        accessToken = api.accessToken,
    )

    /** Throws IOException when the server doesn't answer; any status is an answer. Cancelling cancels the call. */
    suspend fun call(api: ApiClient, method: String, path: String, body: JsonElement? = null, headers: Map<String, String> = emptyMap()): Reply {
        val base = requireNotNull(api.baseUrl).trimEnd('/')
        val payload = body?.toString() ?: if (method == "POST") "{}" else null
        val request = Request.Builder()
            .url(base + path)
            .header("Authorization", authorization(api))
            .header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .method(method, payload?.toRequestBody(JsonType))
            .build()
        val response = client.newCall(request).await()
        return response.use { r -> Reply(r.code, r.body.string(), r.header("X-Seedy-Two-Step") == "1") }
    }

    private val JsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }
}

/** The person's own two-step settings and sign-in requests; [api] is signed in as them. */
class TwoStepApi(private val api: ApiClient) {
    private suspend fun call(method: String, path: String, body: JsonElement? = null) = TwoStepHttp.call(api, method, path, body)

    private fun TwoStepHttp.Reply.orThrow(): TwoStepHttp.Reply = if (ok) this else throw TwoStepError(status)

    /** Null on a server without two-step (an older plugin). */
    suspend fun state(): TwoStepState? {
        val r = call("GET", "/Seedy/Me/TwoStep")
        if (r.status == 404) return null
        return r.orThrow().decode(TwoStepState.serializer())
    }

    /** The requests waiting on this phone; waits up to [wait] seconds (at most 25) for one to come. */
    suspend fun requests(wait: Int = 0): List<SignInRequest> =
        call("GET", "/Seedy/Me/TwoStep/Requests?wait=$wait").orThrow().decode(kotlinx.serialization.builtins.ListSerializer(SignInRequest.serializer()))

    /** The number tapped, or null for "Not me" (a wrong number stops the sign-in too). Null: it isn't waiting any more. */
    suspend fun answer(id: String, number: Int?): SignInRequest? {
        val r = call("POST", "/Seedy/Me/TwoStep/Requests/$id/Answer", buildJsonObject { put("number", number) })
        if (r.status == 404) return null
        return r.orThrow().decode(SignInRequest.serializer())
    }

    /** "Approve sign-ins on this phone" ([id] null: this device). False: it's the last way in (409) or not a Seedy phone. */
    suspend fun setPhone(id: String?, on: Boolean): Boolean {
        val r = call("POST", "/Seedy/Me/TwoStep/Phones", buildJsonObject { if (id != null) put("id", id); put("on", on) })
        if (r.status == 404 || r.status == 409) return false
        r.orThrow()
        return true
    }

    suspend fun testPhone(id: String): PhoneStart? {
        val r = call("POST", "/Seedy/Me/TwoStep/Phones/Test", buildJsonObject { put("id", id) })
        if (r.status == 404) return null
        return r.orThrow().decode(PhoneStart.serializer())
    }

    /** A new secret: turning two-step on, or another app ([appOnly]); [add] keeps the other apps (else it replaces them). */
    suspend fun setup(appOnly: Boolean, add: Boolean = false): SetupKey =
        call("POST", "/Seedy/Me/TwoStep/Setup", buildJsonObject { put("appOnly", appOnly); if (add) put("add", true) }).orThrow().decode(SetupKey.serializer())

    /** The new app's first code (and its [name]): the recovery codes to save (none for another app), or null when it's wrong. */
    suspend fun confirm(id: String, code: String, name: String? = null): List<RecoveryCode>? {
        val r = call("POST", "/Seedy/Me/TwoStep/Setup/Confirm", buildJsonObject { put("id", id); put("code", code); if (name != null) put("name", name) })
        if (r.status == 400) return null
        return r.orThrow().decode(RecoveryCodes.serializer()).codes
    }

    suspend fun turnOn(id: String, phones: List<String>): TwoStepState =
        call("POST", "/Seedy/Me/TwoStep/On", buildJsonObject {
            put("id", id)
            put("phones", kotlinx.serialization.json.JsonArray(phones.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }).orThrow().decode(TwoStepState.serializer())

    /** False when the admin asks this profile to keep it on (403). */
    suspend fun turnOff(): Boolean {
        val r = call("POST", "/Seedy/Me/TwoStep/Off")
        if (r.status == 403) return false
        r.orThrow()
        return true
    }

    /** Removes one app ([id]), or every app (null). False when it's the last way in (409). */
    suspend fun removeApp(id: String? = null): Boolean {
        val r = call("DELETE", if (id.isNullOrEmpty()) "/Seedy/Me/TwoStep/App" else "/Seedy/Me/TwoStep/Apps/" + java.net.URLEncoder.encode(id, "UTF-8"))
        if (r.status == 409) return false
        if (r.status == 404) return true
        r.orThrow()
        return true
    }

    /** Renames an app; an empty name shows as "Authenticator app". */
    suspend fun renameApp(id: String, name: String) {
        call("POST", "/Seedy/Me/TwoStep/Apps/" + java.net.URLEncoder.encode(id, "UTF-8"), buildJsonObject { put("name", name) }).orThrow()
    }

    suspend fun codes(): List<RecoveryCode> = call("GET", "/Seedy/Me/TwoStep/Codes").orThrow().decode(RecoveryCodes.serializer()).codes

    /** Ten new codes; the old ones stop working. */
    suspend fun newCodes(): List<RecoveryCode> = call("POST", "/Seedy/Me/TwoStep/Codes").orThrow().decode(RecoveryCodes.serializer()).codes

    suspend fun setMode(mode: String) {
        call("POST", "/Seedy/Me/TwoStep/Mode", buildJsonObject { put("mode", mode) }).orThrow()
    }

    /** Forgets one trusted device, or all of them. */
    suspend fun forgetTrusted(id: String? = null) {
        call("DELETE", "/Seedy/Me/TwoStep/Trusted" + (id?.let { "?id=$it" } ?: "")).orThrow()
    }

    /** Trusts this device for 30 days (after turning two-step on here): the token for its next sign-in, or null. */
    suspend fun trustThis(): String? {
        val r = call("POST", "/Seedy/Me/TwoStep/Trusted")
        if (!r.ok) return null
        return r.decode(StepReply.serializer()).trustToken
    }
}
