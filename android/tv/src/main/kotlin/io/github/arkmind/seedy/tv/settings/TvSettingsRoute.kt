package io.github.arkmind.seedy.tv.settings

import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.feature.SettingsViewModel
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.shell.TvPlace
import io.github.arkmind.seedy.tv.shell.TvRail
import io.github.arkmind.seedy.tv.shell.tvPlaces
import io.github.arkmind.seedy.tv.shell.tvQuietPlaces
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.currentSession
import io.github.arkmind.seedy.ui.update.rememberUpdateRow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Settings on the TV (boards "Android TV · Settings · …"), with the rail lit on Settings. */
@Composable
fun TvSettingsRoute(appVersion: String, onPlace: (TvPlace) -> Unit = {}) {
    val session = currentSession()
    val core = checkNotNull(LocalCore.current)
    val nav = LocalTvNav.current
    val vm = viewModel { SettingsViewModel(core, session) }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.load("profile", "homescreen", "playback", "subtitles", "wrapped") }
    val viewer = LocalViewer.current
    val places = remember(viewer.watchlist, viewer.requests) { tvPlaces(viewer.watchlist, viewer.requests) }
    // Whether there are any: a download's progress doesn't compose the page again.
    val mine = remember(session) { OfflineSync.keyOf(session) }
    val downloads by remember(core, mine) { core.offline.entries.map { it[mine].orEmpty().isNotEmpty() }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(core.offline.entries.value[mine].orEmpty().isNotEmpty())
    val quiet = remember(viewer.watchlist, downloads) { tvQuietPlaces(viewer.watchlist, downloads) }
    // The page's panels (Ask “Are you still watching?”) are drawn over the rail too.
    val overlay = remember { OverlayHost() }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalOverlayHost provides overlay) {
            TvSettingsScreen(
                state, vm, appVersion, onLeave = nav::back, onWrapped = { state.wrappedYears.firstOrNull()?.let { nav.go(TvRoute.Wrapped(it)) } },
                onDownloads = { nav.go(TvRoute.Downloads) }, updates = rememberUpdateRow(),
            )
        }
        // The rail's places are the shell's: picking one leaves Settings for it.
        TvRail(places, quiet = quiet, current = null, onPlace = onPlace, onProfile = vm::switchProfile, onSettings = {}, settingsCurrent = true) // no-op: already on Settings
        overlay.content?.invoke()
    }
}
