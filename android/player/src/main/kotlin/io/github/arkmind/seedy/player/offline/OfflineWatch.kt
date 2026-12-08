package io.github.arkmind.seedy.player.offline

import android.content.Context
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.offline.Connectivity
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.session.UserSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * While signed in (phone and TV): starts the download engine (downloads pick up where they stopped), keeps Smart
 * Download's background pass scheduled, tidies watched downloads, and when the connection goes for a few seconds
 * (outside the player) switches to offline mode if this profile has something saved and Settings › Go offline on its
 * own is on.
 */
object OfflineWatch {
    suspend fun run(context: Context, core: SeedyCore, session: UserSession, playing: () -> Boolean) {
        OfflineEngine.get(context)
        SmartDownload.schedule(context)
        runCatching { SmartDownload.tidy(context, core, OfflineSync.keyOf(session)) }
        if (core.device.current.smartDownload) SmartDownload.soon(context)
        Connectivity.flow(context).collectLatest { online ->
            if (online) return@collectLatest
            delay(4000)
            while (playing()) delay(2000)
            if (core.device.current.offlineAuto && !Connectivity.online(context)) core.sessions.goOffline()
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
