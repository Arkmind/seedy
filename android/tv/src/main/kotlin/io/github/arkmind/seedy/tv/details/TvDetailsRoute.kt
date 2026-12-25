package io.github.arkmind.seedy.tv.details

import org.jellyfin.sdk.model.api.BaseItemDto
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import io.github.arkmind.seedy.core.feature.DetailsViewModel
import io.github.arkmind.seedy.core.seedy.canRequest
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.nav.TvRoute
import io.github.arkmind.seedy.tv.offline.rememberTvSaved
import io.github.arkmind.seedy.tv.parts.TvToast
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.seasons.TvRequestSeasonsDialog
import io.github.arkmind.seedy.ui.components.openUrl
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.currentSession
import java.util.UUID

/**
 * [latest], except while the page fades in: until it's there it shows what it opened with, and the server's answers wait
 * (140 ms at most), as laying the page out again would hold the fade. Not [ready] (nothing to show yet): the latest.
 */
@Composable
private fun <T> heldWhileEntering(latest: T, ready: Boolean): T {
    val page = LocalNavAnimatedContentScope.current.transition
    val entering = page.currentState == EnterExitState.PreEnter && page.targetState == EnterExitState.Visible
    val first = remember { arrayOfNulls<Any?>(1) }
    if (ready && first[0] == null) first[0] = latest
    @Suppress("UNCHECKED_CAST")
    return if (entering && first[0] != null) first[0] as T else latest
}

/** Boards "Android TV · Series details" and "· Request seasons". */
@Composable
fun TvDetailsRoute(id: UUID, known: BaseItemDto? = null) {
    val session = currentSession()
    val nav = LocalTvNav.current
    val context = LocalContext.current
    val images = LocalViewer.current.images
    val vm = viewModel(key = "details:$id") { DetailsViewModel(session, id, known) }
    val latest by vm.state.collectAsStateWithLifecycle()
    val state = heldWhileEntering(latest, ready = latest.item != null)
    val watchlist = session.watchlist
    val keys = watchlist?.keys?.collectAsStateWithLifecycle()
    // Back from the player: progress and watched marks may have changed.
    LaunchedEffect(Unit) { vm.refresh() }
    var ask by rememberSaveable { mutableStateOf<List<Int>?>(null) }
    val play = remember { FocusRequester() }
    val saved = rememberTvSaved(session, state, onDownloads = { nav.go(TvRoute.Downloads) })
    Box(Modifier.fillMaxSize()) {
        TvDetailsScreen(
            state,
            TvDetailsActions(
                onPlay = { vm.play(nav::play, nav::playFromStart) },
                onStartOver = { latest.item?.let(nav::playFromStart) },
                onEpisode = nav::play,
                onOpen = nav::open,
                onTrailer = {
                    vm.trailer { trailer ->
                        when (trailer) {
                            is DetailsViewModel.Trailer.Local -> nav.play(trailer.item)
                            // YouTube's TV app takes the link (Android TV has it).
                            is DetailsViewModel.Trailer.Url -> context.openUrl(trailer.url)
                        }
                    }
                },
                onPlayed = vm::togglePlayed,
                onFavorite = vm::toggleFavorite,
                onWatchlist = watchlist?.let { list -> { latest.item?.let { list.set(it, !list.has(it)) } } },
                watchlisted = state.item?.let { keys?.value?.has(it) } == true,
                onShuffle = { vm.shuffle(nav::play) },
                onSeason = vm::selectSeason,
                onRequest = { ask = it },
                saved = saved.ui,
            ),
            canRequest = session.canRequest,
            playFocus = play,
        )
        val item = state.item
        val target = item?.let { vm.seasonsTarget(images?.poster(it, 300), images?.backdrop(it, 1280)) }
        if (ask != null && target != null) {
            TvRequestSeasonsDialog(target, onDismiss = { ask = null }, onDone = vm::markRequested, details = state.seerr, initial = ask, returnFocus = { play.requestFocus() })
        }
        saved.Dialogs()
        TvToast(saved.message, onDone = { saved.message = null }, start = 96.bp)
    }
}
