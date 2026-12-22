package io.github.arkmind.seedy.mobile.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.feature.SettingsViewModel
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.settings.MyDevicesViewModel
import io.github.arkmind.seedy.core.settings.TwoStepViewModel
import io.github.arkmind.seedy.mobile.nav.LocalMobileNav
import io.github.arkmind.seedy.mobile.nav.Route
import io.github.arkmind.seedy.ui.components.NotYet
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.currentSession
import io.github.arkmind.seedy.ui.update.rememberUpdateRow

/**
 * One settings page (boards "Android · Settings · …"): [page] is "profile", "home", "playback", "advanced",
 * "subtitles", "display", "gestures", "about", "devices", "twostep" or "downloads"; "libraries" is Home screen opened on its libraries.
 */
@Composable
fun SettingsPageRoute(page: String, appVersion: String) {
    val session = currentSession()
    val core = checkNotNull(LocalCore.current)
    val nav = LocalMobileNav.current
    // Downloads stays on this phone (and opens offline): no server settings to load.
    if (page == "downloads") return DownloadsPage(session, onBack = nav::back, onManage = { nav.go(Route.Downloads) })
    if (page == "twostep") {
        val vm = viewModel { TwoStepViewModel(core, session) }
        val state by vm.state.collectAsStateWithLifecycle()
        return TwoStepPage(state, vm, settingsNav(nav))
    }
    val vm = viewModel { SettingsViewModel(core, session) }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(page) { vm.load(if (page == "home" || page == "libraries") "homescreen" else page) }
    val to = settingsNav(nav)
    when (page) {
        "profile" -> ProfilePage(state, vm, to)
        "home" -> HomeScreenPage(state, vm, to)
        "libraries" -> HomeScreenPage(state, vm, to, focus = "libraries")
        "playback" -> PlaybackPage(state, vm, to)
        "advanced" -> AdvancedPage(state, vm, to)
        "subtitles" -> SubtitlesPage(state, vm, to)
        "display" -> DisplayPage(state, vm, to)
        "gestures" -> GesturesPage(state, vm, to)
        "about" -> AboutPage(state, appVersion, to, rememberUpdateRow())
        "devices" -> {
            val devices = viewModel { MyDevicesViewModel(session) }
            val list by devices.state.collectAsStateWithLifecycle()
            MyDevicesPage(list, devices, to)
        }
        else -> NotYet(t("Settings"))
    }
}
