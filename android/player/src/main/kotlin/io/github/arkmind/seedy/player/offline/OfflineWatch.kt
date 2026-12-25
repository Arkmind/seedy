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

/**
 * While signed in (phone and TV): starts the download engine when there's something for it (downloads pick up where they
 * stopped; otherwise the first download starts it), keeps Smart Download's background pass scheduled, tidies watched
 * downloads, saves the pictures of shows and the styled subtitles of titles saved before they came along, and switches to
 * offline mode (outside the player) when this profile has something saved and Settings › Go offline on its own is on: a
 * few seconds after the connection goes, or when the server stops answering.
 */
object OfflineWatch {
    suspend fun run(context: Context, core: SeedyCore, session: UserSession, playing: () -> Boolean): Unit = coroutineScope {
        // Its cache and database cost a slow device a good moment, just as Home draws: most never save anything.
        core.offline.load()
        val needed = core.offline.keys().isNotEmpty() || core.device.current.smartDownload ||
            withContext(Dispatchers.IO) { OfflineEngine.hasVideos(context) }
        if (needed) OfflineEngine.get(context)
        SmartDownload.schedule(context)
        runCatching { SmartDownload.tidy(context, core, OfflineSync.keyOf(session)) }
        if (core.device.current.smartDownload) SmartDownload.soon(context)
        launch { runCatching { OfflineDownloads.showArt(core, session) } }
        launch { runCatching { OfflineDownloads.styledSubtitles(core, session) } }
        launch {
            Connectivity.flow(context).collectLatest { online ->
                if (online) return@collectLatest
                delay(4000)
                while (playing()) delay(2000)
                if (core.device.current.offlineAuto && !Connectivity.online(context)) core.sessions.goOffline()
            }
        }
        // The network looks fine but a request got no answer, or none has come for a few seconds (Wi-Fi or a VPN with no
        // way out, the server away): ask the server on a connection of its own, and when it doesn't answer, what's saved.
        launch {
            ServerReach.state.collectLatest { r ->
                val since = r.waitingSince
                when {
                    r.failed -> Unit
                    since != null -> delay((since + 5000 - System.currentTimeMillis()).coerceAtLeast(0))
                    else -> return@collectLatest
                }
                while (playing()) delay(2000)
                if (!core.device.current.offlineAuto) return@collectLatest
                if (!withContext(Dispatchers.IO) { ServerReach.answers(session.api.baseUrl.orEmpty()) }) core.sessions.goOffline()
            }
        }
        Unit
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
