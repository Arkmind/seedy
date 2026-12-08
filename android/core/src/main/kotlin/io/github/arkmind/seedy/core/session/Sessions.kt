package io.github.arkmind.seedy.core.session

import android.content.Context
import io.github.arkmind.seedy.core.data.AppStore
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.seedy.SeedyApi
import io.github.arkmind.seedy.core.seedy.SeedyMe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.android.androidDevice
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.AuthenticationResult
import org.jellyfin.sdk.model.api.UserDto
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface SessionState {
    data object Starting : SessionState
    /** No server yet: the app opens on "Add a server". */
    data object NoServer : SessionState
    /** A server is chosen and nobody is signed in: "Who's watching?". */
    data class SignedOut(val server: SavedServer) : SessionState
    /** The server didn't answer while reopening the last profile's session. */
    data class Unreachable(val server: SavedServer) : SessionState
    data class SignedIn(val session: UserSession) : SessionState
}

/** One person signed in on one server. */
class UserSession internal constructor(
    val server: SavedServer,
    val account: SavedAccount,
    val api: ApiClient,
    user: UserDto,
    me: SeedyMe?,
) {
    private val _user = MutableStateFlow(user)

    /** The person as Jellyfin knows them, with their Jellyfin settings (UserConfiguration); refreshed after a change. */
    val userFlow: StateFlow<UserDto> = _user.asStateFlow()
    val user: UserDto get() = _user.value
    val userId: UUID get() = user.id

    /** Jellyfin settings or the picture changed: the screens and players opened from now on use them. */
    fun updateUser(user: UserDto) {
        _user.value = user
    }

    private val _seedy = MutableStateFlow(me)

    /** Seedy's view of this person, or null on plain Jellyfin (and when the plugin didn't answer). */
    val seedyFlow: StateFlow<SeedyMe?> = _seedy.asStateFlow()
    val seedy: SeedyMe? get() = _seedy.value

    /** The plugin's API when the server runs Seedy. */
    val seedyApi: SeedyApi? = if (me != null) SeedyApi(api) else null

    /** The person's watchlist, on a Seedy that keeps them (it then takes Favorites' place in the tabs and the TV rail). */
    val watchlist: io.github.arkmind.seedy.core.watchlist.Watchlist? =
        if (me?.watchlist == true) io.github.arkmind.seedy.core.watchlist.Watchlist(io.github.arkmind.seedy.core.watchlist.WatchlistApi(api)).also { it.load() } else null

    /** Watched and favorite marks set from menus, for every screen showing those titles. */
    val marks: io.github.arkmind.seedy.core.browse.ItemMarks = io.github.arkmind.seedy.core.browse.ItemMarks { io.github.arkmind.seedy.core.browse.Browse(this) }

    /** Settings saved: the screens and players opened from now on use them. */
    fun updatePrefs(prefs: io.github.arkmind.seedy.core.seedy.UserPrefs) {
        _seedy.value = _seedy.value?.copy(prefs = prefs)
    }

    /** Reads Seedy's view of this person again (an admin changed the branding or defaults): the app follows at once. */
    suspend fun refreshSeedy() {
        val api = seedyApi ?: return
        withContext(Dispatchers.IO) { runCatching { api.me() }.getOrNull() }?.let { _seedy.value = it }
    }

    /** Requests (Seerr) are shown only when Seedy is installed and connected to Seerr. */
    val hasRequests: Boolean get() = seedy?.requests?.connected == true
}

/** Opens, switches and ends sessions; the app's screens follow [state]. */
class Sessions(context: Context, private val jellyfin: Jellyfin, private val store: AppStore) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Starting)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val device = androidDevice(context)

    /** Tokens of people who turned off "Stay signed in": kept until the app closes. Keyed "serverId:userId". */
    private val memoryTokens = ConcurrentHashMap<String, String>()

    /** A client for [server], signed in when a token is given. */
    fun apiFor(server: SavedServer, deviceId: String = deviceIdFor(server, ""), token: String? = null): ApiClient =
        jellyfin.createApi(baseUrl = server.address, accessToken = token, deviceInfo = DeviceInfo(id = deviceId, name = device.name))

    /**
     * The device id a profile signs in with. Each profile gets its own, because Jellyfin ends a device's other
     * sessions when someone signs in with the same id; it stays the same for that name, so signing in again replaces
     * the old session instead of adding one.
     */
    fun deviceIdFor(server: SavedServer, userName: String): String =
        "seedy-" + sha256("${device.id}:${server.id}:${userName.lowercase()}").take(32)

    /** Quick Connect doesn't know who will approve it, so each attempt gets a fresh id. */
    fun quickConnectDeviceId(): String = "seedy-qc-" + UUID.randomUUID().toString().replace("-", "")

    fun tokenFor(server: SavedServer, account: SavedAccount): String? =
        account.token ?: memoryTokens[key(server, account.userId)]

    /**
     * On launch: reopens the last profile's session on the last server, or shows where to start. [answered] runs once
     * the server has answered, just before the session opens: "Server unreachable" holds the hand-over there while
     * Medu says it's back online.
     */
    suspend fun start(answered: suspend () -> Unit = {}) {
        val server = store.current().currentServer ?: return set(SessionState.NoServer)
        val account = server.account(server.lastUserId)
        val token = account?.let { tokenFor(server, it) }
        if (account == null || token == null) {
            set(SessionState.SignedOut(server))
            recheck(server)
        } else {
            resume(server, account, token, answered)
        }
    }

    /** Signed out, the profiles show the server's branding: ask again whether Seedy is there (it may be new). */
    private suspend fun recheck(server: SavedServer) {
        val seedy = withContext(Dispatchers.IO) { SeedyApi.probe(jellyfin.createApi(baseUrl = server.address), unanswered = server.seedy) }
        if (seedy == server.seedy) return
        store.updateServer(server.id) { it.copy(seedy = seedy) }
        val now = state.value
        if (now is SessionState.SignedOut && now.server.id == server.id) set(SessionState.SignedOut(now.server.copy(seedy = seedy)))
    }

    /**
     * Opens a saved session. False when it can't: the token was revoked (sign in again) or the server is away.
     * [answered] runs once the server has answered, just before the session opens.
     */
    suspend fun resume(server: SavedServer, account: SavedAccount, token: String, answered: suspend () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        val api = apiFor(server, account.deviceId, token)
        try {
            val user = api.userApi.getCurrentUser().content
            open(server, account, api, user, answered)
            true
        } catch (e: InvalidStatusException) {
            if (e.status == 401) forget(server, account.userId)
            set(SessionState.SignedOut(fresh(server)))
            false
        } catch (_: ApiClientException) {
            set(SessionState.Unreachable(server))
            false
        }
    }

    /** Saves a new session (password or Quick Connect) and opens it. */
    suspend fun completeSignIn(server: SavedServer, deviceId: String, result: AuthenticationResult, remember: Boolean) {
        val user = requireNotNull(result.user)
        val token = requireNotNull(result.accessToken)
        val account = SavedAccount(
            userId = user.id.toString(),
            name = user.name.orEmpty(),
            deviceId = deviceId,
            token = token.takeIf { remember },
            imageTag = user.primaryImageTag,
        )
        if (remember) memoryTokens.remove(key(server, account.userId)) else memoryTokens[key(server, account.userId)] = token
        store.updateServer(server.id) { s -> s.copy(accounts = s.accounts.filter { it.userId != account.userId } + account) }
        open(fresh(server), account, apiFor(server, deviceId, token), user)
    }

    /**
     * A session for work done away from the screens (the TV home screen's rows): the open one when it's this profile's,
     * else a new one that leaves what the app shows alone. Null without a token; throws when the server says no (401:
     * signed out elsewhere) or doesn't answer.
     */
    suspend fun background(server: SavedServer, account: SavedAccount): UserSession? {
        (state.value as? SessionState.SignedIn)?.session
            ?.takeIf { it.server.id == server.id && it.account.userId == account.userId }
            ?.let { return it }
        val token = tokenFor(server, account) ?: return null
        return withContext(Dispatchers.IO) {
            val api = apiFor(server, account.deviceId, token)
            val user = api.userApi.getCurrentUser().content
            val seedy = SeedyApi.probe(api, unanswered = server.seedy)
            val me = if (seedy != null) runCatching { SeedyApi(api).me() }.getOrNull() else null
            UserSession(server.copy(seedy = seedy), account, api, user, me)
        }
    }

    /** Back to "Who's watching?"; every saved session stays. */
    suspend fun switchProfile() {
        val server = when (val s = state.value) {
            is SessionState.SignedIn -> s.session.server
            is SessionState.Unreachable -> s.server
            else -> return
        }
        set(SessionState.SignedOut(fresh(server)))
    }

    /** Ends this profile's session on the server and forgets it on this device. */
    suspend fun signOut() {
        val session = (state.value as? SessionState.SignedIn)?.session ?: return
        withContext(Dispatchers.IO) { runCatching { session.api.sessionApi.reportSessionEnded() } }
        forget(session.server, session.account.userId)
        set(SessionState.SignedOut(fresh(session.server)))
    }

    /** Makes [server] the current one and opens its last profile, if it has one. */
    suspend fun useServer(server: SavedServer) {
        store.update { it.copy(currentServerId = server.id) }
        start()
    }

    private suspend fun open(server: SavedServer, account: SavedAccount, api: ApiClient, user: UserDto, answered: suspend () -> Unit = {}) {
        // Asked again each time: the plugin may have been installed, updated or removed since the server was added.
        val seedy = withContext(Dispatchers.IO) { SeedyApi.probe(api, unanswered = server.seedy) }
        val me = if (seedy != null) withContext(Dispatchers.IO) { runCatching { SeedyApi(api).me() }.getOrNull() } else null
        answered()
        store.update { d ->
            d.copy(
                currentServerId = server.id,
                servers = d.servers.map { if (it.id == server.id) it.copy(lastUserId = account.userId, seedy = seedy) else it },
            )
        }
        set(SessionState.SignedIn(UserSession(server.copy(seedy = seedy), account, api, user, me)))
    }

    private suspend fun forget(server: SavedServer, userId: String) {
        memoryTokens.remove(key(server, userId))
        store.updateServer(server.id) { s ->
            s.copy(
                accounts = s.accounts.map { if (it.userId == userId) it.copy(token = null) else it },
                lastUserId = if (s.lastUserId == userId) null else s.lastUserId,
            )
        }
    }

    private suspend fun fresh(server: SavedServer): SavedServer =
        store.current().servers.firstOrNull { it.id == server.id } ?: server

    private fun set(state: SessionState) {
        _state.value = state
    }

    private fun key(server: SavedServer, userId: String) = "${server.id}:$userId"

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
