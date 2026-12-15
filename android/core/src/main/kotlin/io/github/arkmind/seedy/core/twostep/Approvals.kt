package io.github.arkmind.seedy.core.twostep

import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** A sign-in request waiting on this phone, for one of the profiles signed in here. */
data class Approval(val serverId: String, val userId: String, val request: SignInRequest) {
    val expiresAt: Instant? get() = instantOf(request.expiresAt)

    fun expired(now: Instant = Instant.now()): Boolean = expiresAt?.let { !now.isBefore(it) } == true
}

/**
 * "Approve sign-ins on this phone": there's no push channel (the server is self-hosted, no Firebase), so while the
 * app runs, each profile signed in here whose phone approves sign-ins keeps a long poll open on
 * /Seedy/Me/TwoStep/Requests (25 s at a time). [refresh] (each time the app comes back, and after the setting
 * changes) asks the server which profiles approve, starts and stops their polls, and picks up what's waiting.
 * The phone app shows [waiting] (the approve screen in front, a notification behind, via [onNew]).
 */
object Approvals {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loops = ConcurrentHashMap<String, Job>()
    private val seen = ConcurrentHashMap.newKeySet<String>()
    /** Closed here without an answer: they stay out of [waiting] while the server keeps them. */
    private val dismissed = ConcurrentHashMap.newKeySet<String>()
    private val refreshing = Mutex()

    private val _waiting = MutableStateFlow<List<Approval>>(emptyList())

    /** The requests waiting for an answer here, newest first. */
    val waiting: StateFlow<List<Approval>> = _waiting.asStateFlow()

    /** A request seen for the first time (the phone app posts its notification when it's in the background). */
    @Volatile
    var onNew: ((Approval) -> Unit)? = null

    private fun key(serverId: String, userId: String) = "$serverId:$userId"

    /** Looks again at every profile signed in here, in the background. */
    fun refresh(core: SeedyCore) {
        scope.launch { refreshNow(core) }
    }

    /** Which profiles approve sign-ins on this phone: their polls run (and bring what's waiting), the others' stop. */
    suspend fun refreshNow(core: SeedyCore) = refreshing.withLock {
        val data = core.store.current()
        val live = mutableSetOf<String>()
        for (server in data.servers) {
            if (server.seedy == null) continue
            for (account in server.accounts) {
                val token = core.sessions.tokenFor(server, account) ?: continue
                val k = key(server.id, account.userId)
                live += k
                val api = TwoStepApi(core.sessions.apiFor(server, account.deviceId, token))
                val state = try {
                    api.state()
                } catch (e: TwoStepError) {
                    if (e.status == 401) null else continue
                } catch (_: IOException) {
                    // Away from the server: a running poll keeps trying on its own.
                    continue
                } catch (_: Exception) {
                    continue
                }
                if (state?.approvesHere == true) poll(core, server, account, token) else stop(k)
            }
        }
        for (k in loops.keys.toList()) if (k !in live) stop(k)
    }

    private fun stop(k: String) {
        loops.remove(k)?.cancel()
        _waiting.update { list -> list.filter { key(it.serverId, it.userId) != k } }
    }

    /** The setting changed here: the poll starts or stops at once. */
    fun approving(core: SeedyCore, server: SavedServer, account: SavedAccount, on: Boolean) {
        val token = core.sessions.tokenFor(server, account) ?: return
        if (on) poll(core, server, account, token) else stop(key(server.id, account.userId))
    }

    private fun poll(core: SeedyCore, server: SavedServer, account: SavedAccount, token: String) {
        val k = key(server.id, account.userId)
        if (loops[k]?.isActive == true) return
        loops[k] = scope.launch {
            val api = TwoStepApi(core.sessions.apiFor(server, account.deviceId, token))
            var backoff = 2_000L
            while (isActive) {
                try {
                    val list = api.requests(wait = 25)
                    backoff = 2_000L
                    // The server answers at once while one is waiting: look again in a moment.
                    if (sync(server.id, account.userId, list)) continue
                    if (list.isNotEmpty()) delay(3_000)
                } catch (e: TwoStepError) {
                    // Signed out elsewhere, or the plugin stopped knowing two-step.
                    if (e.status == 401 || e.status == 404) break
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000)
                } catch (_: IOException) {
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000)
                }
            }
            loops.remove(k)
        }
    }

    /** What the server says waits for this profile; true when something new came. */
    private fun sync(serverId: String, userId: String, list: List<SignInRequest>): Boolean {
        val k = key(serverId, userId)
        val now = Instant.now()
        val fresh = list.filter { it.state == "pending" && it.id !in dismissed }.map { Approval(serverId, userId, it) }.filter { !it.expired(now) }
        val new = fresh.filter { seen.add(it.request.id) }
        _waiting.update { current -> (fresh + current.filter { key(it.serverId, it.userId) != k }).sortedByDescending { it.request.createdAt } }
        new.forEach { a -> onNew?.invoke(a) }
        return new.isNotEmpty()
    }

    /** The request with [id] (a notification's), asking the server when this run of the app hasn't seen it. */
    suspend fun find(core: SeedyCore, serverId: String, userId: String, id: String): Approval? {
        dismissed.remove(id)
        _waiting.value.firstOrNull { it.request.id == id }?.let { return it }
        val (server, account, token) = accountOf(core, serverId, userId) ?: return null
        val list = runCatching { TwoStepApi(core.sessions.apiFor(server, account.deviceId, token)).requests(0) }.getOrNull() ?: return null
        sync(serverId, userId, list)
        return _waiting.value.firstOrNull { it.request.id == id }
    }

    /**
     * Answers [a]: the number tapped, or null for "No, it wasn't me". The request after it (approved or denied), or
     * null when it wasn't waiting any more (answered on another phone, or too late). Throws when the server is away.
     */
    suspend fun answer(core: SeedyCore, a: Approval, number: Int?): SignInRequest? {
        val (server, account, token) = accountOf(core, a.serverId, a.userId) ?: return null
        val r = TwoStepApi(core.sessions.apiFor(server, account.deviceId, token)).answer(a.request.id, number)
        drop(a)
        return r
    }

    /** Tests sent from this phone to itself, by profile: the number Settings showed (the approve screen covers it). */
    private val tests = ConcurrentHashMap<String, Int>()

    fun testSent(serverId: String, userId: String, number: Int) {
        tests[key(serverId, userId)] = number
    }

    /** The number of a test this phone sent to itself, when [a] is that test. */
    fun testNumber(a: Approval): Int? =
        tests[key(a.serverId, a.userId)]?.takeIf { a.request.test && it in a.request.options }

    /** Leaves [a] out of [waiting] (it ran out, or the person closed it without answering). */
    fun drop(a: Approval) {
        dismissed += a.request.id
        _waiting.update { list -> list.filter { it.request.id != a.request.id } }
    }

    private suspend fun accountOf(core: SeedyCore, serverId: String, userId: String): Triple<SavedServer, SavedAccount, String>? {
        val server = core.store.current().servers.firstOrNull { it.id == serverId } ?: return null
        val account = server.account(userId) ?: return null
        val token = core.sessions.tokenFor(server, account) ?: return null
        return Triple(server, account, token)
    }
}
