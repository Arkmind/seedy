package io.github.arkmind.seedy.core.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import java.io.IOException

/**
 * Whether the server answers, as the app's own requests find out (no extra traffic): [failing] once a request got no
 * answer at all (no route, timed out, refused), and no longer once one gets any answer, an error included. Requests
 * the app gave up on (left the page) don't count.
 */
object ServerReach {
    private val _failing = MutableStateFlow(false)
    val failing: StateFlow<Boolean> = _failing.asStateFlow()

    /** On the app's Jellyfin client (SeedyCore). */
    internal val interceptor = Interceptor { chain ->
        val response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            if (!chain.call().isCanceled()) _failing.value = true
            throw e
        }
        _failing.value = false
        response
    }
}
