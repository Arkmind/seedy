package io.github.arkmind.seedy.player.offline

import android.content.Context
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.offline.Connectivity
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.session.ServerReach
import io.github.arkmind.seedy.core.session.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.systemApi

/**
 * While signed in (phone and TV): starts the download engine (downloads pick up where they stopped), keeps Smart
 * Download's background pass scheduled, tidies watched downloads, saves the pictures of shows saved before they came
 * along, and switches to offline mode (outside the player) when this profile has something saved and Settings › Go
 * offline on its own is on: a few seconds after the connection goes, or when the server stops answering.
 */
object OfflineWatch {
    suspend fun run(context: Context, core: SeedyCore, session: UserSession, playing: () -> Boolean): Unit = coroutineScope {
        OfflineEngine.get(context)
        SmartDownload.schedule(context)
        runCatching { SmartDownload.tidy(context, core, OfflineSync.keyOf(session)) }
        if (core.device.current.smartDownload) SmartDownload.soon(context)
        launch { runCatching { OfflineDownloads.showArt(core, session) } }
        launch {
            Connectivity.flow(context).collectLatest { online ->
                if (online) return@collectLatest
                delay(4000)
                while (playing()) delay(2000)
                if (core.device.current.offlineAuto && !Connectivity.online(context)) core.sessions.goOffline()
            }
        }
        // The network looks fine but a request got no answer (Wi-Fi or a VPN with no way out, the server away): ask the
        // server once more, and when it still doesn't answer, what's saved.
        launch {
            ServerReach.failing.collectLatest { failing ->
                if (!failing) return@collectLatest
                while (playing()) delay(2000)
                if (core.device.current.offlineAuto && !answers(session)) core.sessions.goOffline()
            }
        }
        Unit
    }

    /** Whether the server answers at all (an error is an answer). */
    private suspend fun answers(session: UserSession): Boolean = withContext(Dispatchers.IO) {
        try {
            session.api.systemApi.getPingSystem()
            true
        } catch (_: InvalidStatusException) {
            true
        } catch (_: ApiClientException) {
            false
        }
    }

    /**
     * Offline mode (phone and TV): while there's a connection, tries the server again, less and less often, until it
     * answers (the network often comes back before the server can be reached). Waits while [playing].
     */
    suspend fun reconnect(context: Context, core: SeedyCore, playing: () -> Boolean) {
        Connectivity.flow(context).collectLatest { online ->
            if (!online) return@collectLatest
            var wait = 1500L
            while (true) {
                delay(wait)
                if (playing()) {
                    wait = 2000L
                    continue
                }
                if (core.sessions.goOnline()) return@collectLatest
                wait = (wait * 2).coerceAtMost(30_000L)
            }
        }
    }
}
