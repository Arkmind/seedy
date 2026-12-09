package io.github.arkmind.seedy.core.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Whether the server answers, as the app's own requests find out (no extra traffic): the last request got no answer at
 * all ([State.failed]: no route, timed out, refused), or requests have been out since [State.waitingSince] without
 * any answer. Any answer, an error included, means the server is there. Requests the app gave up on don't count.
 */
object ServerReach {
    data class State(val failed: Boolean = false, val waitingSince: Long? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var out = 0

    /** On the app's Jellyfin client (SeedyCore). */
    internal val interceptor = Interceptor { chain ->
        started()
        val response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            ended(answered = false, counts = !chain.call().isCanceled())
            throw e
        }
        ended(answered = true, counts = true)
        response
    }

    @Synchronized
    private fun started() {
        out++
        if (_state.value.waitingSince == null) _state.value = _state.value.copy(waitingSince = System.currentTimeMillis())
    }

    @Synchronized
    private fun ended(answered: Boolean, counts: Boolean) {
        out = (out - 1).coerceAtLeast(0)
        val s = _state.value
        _state.value = State(
            failed = if (counts) !answered else s.failed,
            waitingSince = when {
                out == 0 -> null
                answered -> System.currentTimeMillis()
                else -> s.waitingSince
            },
        )
    }

    /**
     * Whether the server at [baseUrl] answers within a few seconds (an error is an answer), on a connection of its
     * own: the app's may be stuck waiting on a network that went.
     */
    fun answers(baseUrl: String): Boolean = runCatching {
        val c = URL(baseUrl.trimEnd('/') + "/System/Ping").openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        c.useCaches = false
        try {
            c.responseCode
            true
        } finally {
            c.disconnect()
        }
    }.getOrDefault(false)
}
