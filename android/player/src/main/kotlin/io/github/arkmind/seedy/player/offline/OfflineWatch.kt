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
}
