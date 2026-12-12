package io.github.arkmind.seedy.mobile.details

import android.os.Environment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.arkmind.seedy.core.browse.Downloads
import io.github.arkmind.seedy.core.feature.DetailsViewModel
import io.github.arkmind.seedy.core.format.episodeTag
import io.github.arkmind.seedy.core.format.isVirtual
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.manage.AddTarget
import io.github.arkmind.seedy.core.manage.BulkViewModel
import io.github.arkmind.seedy.core.seedy.canRequest
import io.github.arkmind.seedy.core.session.withApiKey
import io.github.arkmind.seedy.mobile.admin.system.copyText
import io.github.arkmind.seedy.mobile.manage.ItemMenuSheet
import io.github.arkmind.seedy.mobile.manage.ManageIcons
import io.github.arkmind.seedy.mobile.manage.ManagePerms
import io.github.arkmind.seedy.mobile.manage.ManageSheetHost
import io.github.arkmind.seedy.mobile.manage.MenuEntry
import io.github.arkmind.seedy.mobile.manage.playlistable
import io.github.arkmind.seedy.mobile.manage.rememberManageSheets
import io.github.arkmind.seedy.mobile.nav.LocalMobileNav
import io.github.arkmind.seedy.mobile.nav.MobileNav
import io.github.arkmind.seedy.mobile.nav.Route
import io.github.arkmind.seedy.mobile.offline.rememberSaved
import io.github.arkmind.seedy.mobile.parts.SaveFile
import io.github.arkmind.seedy.mobile.parts.Toast
import io.github.arkmind.seedy.mobile.parts.downloadFiles
import io.github.arkmind.seedy.mobile.seasons.RequestSeasonsSheet
import io.github.arkmind.seedy.ui.components.openUrl
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.currentSession
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

/** Boards "Android · Series details" and "· Request seasons"; the More menu carries the web's DetailsMore. */
@Composable
fun DetailsRoute(id: UUID) {
    val session = currentSession()
    val nav = LocalMobileNav.current
    val context = LocalContext.current
    val images = LocalViewer.current.images
    val vm = viewModel(key = "details:$id") { DetailsViewModel(session, id) }
    val bulk = viewModel(key = "bulk:$id") { BulkViewModel(session) }
    val state by vm.state.collectAsStateWithLifecycle()
    val watchlist = session.watchlist
    val keys = watchlist?.keys?.collectAsStateWithLifecycle()
    val bulkState by bulk.state.collectAsStateWithLifecycle()
    val perms = remember(session) { ManagePerms.of(session) }
    val sheets = rememberManageSheets()
    var menu by remember { mutableStateOf(false) }
    // Back from the player: progress and watched marks may have changed.
    LaunchedEffect(Unit) { vm.refresh() }
    // The seasons the request sheet starts with ticked (empty: every open one); null while it's closed.
    var ask by rememberSaveable { mutableStateOf<List<Int>?>(null) }
    val offline = rememberSaved(session, state, say = bulk::say)
    Box(Modifier.fillMaxSize()) {
        val item = state.item
        DetailsScreen(
            state = state,
            actions = DetailsActions(
                onBack = nav::back,
                onPlay = { vm.play(nav::play, nav::playFromStart) },
                onStartOver = { item?.let(nav::playFromStart) },
                onEpisode = nav::play,
                onOpen = nav::open,
                onTrailer = {
                    vm.trailer { trailer ->
                        when (trailer) {
                            is DetailsViewModel.Trailer.Local -> nav.play(trailer.item)
                            is DetailsViewModel.Trailer.Url -> context.openUrl(trailer.url)
                        }
                    }
                },
                onPlayed = vm::togglePlayed,
                onFavorite = vm::toggleFavorite,
                onWatchlist = if (watchlist != null && item != null) ({
                    val on = !watchlist.has(item)
                    watchlist.set(item, on)
                    val name = item.name.orEmpty()
                    bulk.say(if (on) t("Added {name} to your watchlist", "name" to name) else t("Removed {name} from your watchlist", "name" to name))
                }) else null,
                watchlisted = item != null && keys?.value?.has(item) == true,
                onShuffle = { vm.shuffle(nav::play) },
                saved = offline.ui,
                onSeason = vm::selectSeason,
                onRequest = { ask = it },
                onMore = if (item != null && item.type != BaseItemKind.PERSON) ({
                    // The Delete line says how much goes ("2 seasons · 252 GB"); a playlist or collection takes no files.
                    if (item.canDelete == true && item.type != BaseItemKind.PLAYLIST && item.type != BaseItemKind.BOX_SET) bulk.loadDeleteSub(listOf(item.id.toString()))
                    menu = true
                }) else null,
            ),
            canRequest = session.canRequest,
            bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        )
        val target = item?.let { vm.seasonsTarget(images?.poster(it, 200), images?.backdrop(it, 780)) }
        if (ask != null && target != null) {
            RequestSeasonsSheet(target, onDismiss = { ask = null }, onDone = vm::markRequested, details = state.seerr, initial = ask)
        }
        if (menu && item != null) {
            val add = AddTarget(listOf(item.id.toString()), item.name.orEmpty(), item.type.serialName, images?.poster(item, 120))
            // Movies under the phone's Movies, episodes in their show's folder there.
            val save = { list: List<BaseItemDto> ->
                downloadFiles(context, list.map { SaveFile(session.api.withApiKey("/Items/${it.id}/Download"), Downloads.path(it), it.name.orEmpty()) }, Environment.DIRECTORY_MOVIES)
            }
            val download = Download(
                item = { bulk.say(if (save(listOf(item)) > 0) t("Saving {name}", "name" to item.name.orEmpty()) else t("Couldn’t save {name}", "name" to item.name.orEmpty())) },
                season = if (session.user.policy?.enableContentDownloading == true) ({
                    vm.seasonFiles { season, files ->
                        val name = season.name.orEmpty()
                        val n = files?.let(save) ?: 0
                        bulk.say(
                            when {
                                n > 0 -> tn(n, "Saving {n} episode", "Saving {n} episodes")
                                files?.isEmpty() == true -> t("Nothing to save in {name}", "name" to name)
                                else -> t("Couldn’t save {name}", "name" to name)
                            },
                        )
                    }
                }) else null,
            )
            val streams = Streams.of(item, state, session.user.policy?.enableContentDownloading == true) { path, done ->
                bulk.say(if (copyText(context, "Stream URL", session.api.withApiKey(path))) done else t("Couldn’t copy the stream URL"))
            }
            ItemMenuSheet(item.name.orEmpty(), menuEntries(state, item, perms, bulkState.deleteSub, nav, vm, bulk, download, streams, onSheet = { sheets.show(it, add, item.status == "Continuing") }), { menu = false })
        }
        offline.Sheets()
        ManageSheetHost(sheets, say = { bulk.say(it) }, onDeleted = { _, _ -> nav.back() })
        Toast(bulkState.message, bulk::messageShown, Modifier.align(Alignment.BottomCenter))
    }
}

/** Saving a file to the phone: a file with an arrow into it. */
private val SaveFileIcon = io.github.arkmind.seedy.ui.icons.IconDef(2.2f, "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5", "M12 11v6", "M9 14l3 3 3-3")

/** Saving files from the More menu: the page's movie or episode, and the open season's episodes (when this profile may). */
private class Download(val item: () -> Unit, val season: (() -> Unit)?)

/**
 * Stream URLs for other players, as the web's (Jellyfin's Copy stream URL; only for people who may download): the
 * file (a movie, an episode, or the episode a show's Play starts), and for a show the season and the whole show as
 * M3U8 playlists. [copy] puts a server path, with the token, on the clipboard and says [done].
 */
private class Streams(val file: BaseItemDto?, val season: Pair<UUID, String?>?, val show: UUID?, val copy: (path: String, done: String) -> Unit) {
    companion object {
        fun of(item: BaseItemDto, state: DetailsViewModel.State, mayDownload: Boolean, copy: (String, String) -> Unit): Streams {
            val file = (if (Downloads.isVideoFile(item)) item else state.target?.item)?.takeIf { Downloads.isVideoFile(it) && (it.canDownload ?: mayDownload) }
            val episode = item.type == BaseItemKind.EPISODE
            val season = if (episode) item.seasonId?.let { it to item.seasonName } else state.selectedSeason?.takeIf(Downloads::hasEpisodes)?.let { it.id to it.name }
            val show = if (episode) item.seriesId else item.id.takeIf { item.type == BaseItemKind.SERIES }
            return Streams(file, season.takeIf { mayDownload }, show.takeIf { mayDownload }, copy)
        }
    }
}

/** The More menu's lines for [item], as far as this person may go. */
private fun menuEntries(
    state: DetailsViewModel.State,
    item: BaseItemDto,
    perms: ManagePerms,
    deleteSub: String?,
    nav: MobileNav,
    vm: DetailsViewModel,
    bulk: BulkViewModel,
    download: Download,
    streams: Streams,
    onSheet: (String) -> Unit,
): List<MenuEntry> = buildList {
    val series = item.type == BaseItemKind.SERIES
    if (series) add(MenuEntry(ManageIcons.PlayFromStart, t("Play from the first episode"), run = { bulk.firstEpisode(item.id, nav::play) }))
    // The action row's Download took Shuffle's place.
    if (series) add(MenuEntry(WebIcons.Shuffle, t("Shuffle"), run = { vm.shuffle(nav::play) }))
    state.selectedSeason?.let { season ->
        val eps = state.shownEpisodes.orEmpty().filter { !it.isVirtual }
        val all = eps.isNotEmpty() && eps.all { it.userData?.played == true }
        val name = season.name.orEmpty()
        add(MenuEntry(WebIcons.Check, if (all) t("Mark {name} unwatched", "name" to name) else t("Mark {name} watched", "name" to name), run = vm::toggleSeasonPlayed))
        if (download.season != null && Downloads.hasEpisodes(season)) add(MenuEntry(SaveFileIcon, t("Save {name}'s files", "name" to name), t("To the phone's Movies folder"), run = download.season))
    }
    if (playlistable(item)) add(MenuEntry(ManageIcons.PlaylistAdd, t("Add to playlist"), more = true, run = { onSheet("playlist") }))
    if (perms.collections && item.type != BaseItemKind.BOX_SET && item.type != BaseItemKind.PLAYLIST) {
        add(MenuEntry(ManageIcons.Collection, t("Add to collection"), more = true, run = { onSheet("collection") }))
    }
    // The file itself, in the phone's Movies (the action row's Download keeps titles for offline viewing in Seedy).
    if (item.canDownload == true && Downloads.isVideoFile(item)) add(MenuEntry(SaveFileIcon, t("Save the file"), Downloads.sub(item), run = download.item))
    streams.file?.let { file ->
        val sub = if (file.id == item.id) t("Plays in VLC and other players") else listOf(file.episodeTag, file.name.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
        add(MenuEntry(WebIcons.PlayLine, t("Get stream URL"), sub, run = { streams.copy("/Items/${file.id}/Download", t("Stream URL copied")) }))
    }
    streams.season?.let { (id, name) ->
        val sub = if (name.isNullOrEmpty()) t("An M3U8 playlist") else t("{name} as an M3U8 playlist", "name" to name)
        add(MenuEntry(WebIcons.PlaylistPlay, t("Get season stream URL"), sub, run = { streams.copy("/Seedy/Items/$id/Stream.m3u8", t("Season stream URL copied")) }))
    }
    streams.show?.let { id ->
        add(MenuEntry(WebIcons.PlaylistPlay, t("Get show stream URL"), t("Every season as an M3U8 playlist"), run = { streams.copy("/Seedy/Items/$id/Stream.m3u8", t("Show stream URL copied")) }))
    }
    if (perms.admin) {
        val id = item.id.toString()
        add(MenuEntry(ManageIcons.Edit, t("Edit metadata"), group = t("Manage"), line = isNotEmpty(), run = { nav.go(Route.Admin("metadata", id)) }))
        if (item.type != BaseItemKind.PLAYLIST && item.type != BaseItemKind.BOX_SET) {
            add(MenuEntry(ManageIcons.Identify, t("Identify"), t("Fix a wrong match"), run = { nav.go(Route.Admin("identify", id)) }))
        }
        add(MenuEntry(ManageIcons.Image, t("Edit images"), run = { nav.go(Route.Admin("images", id)) }))
        add(MenuEntry(ManageIcons.Refresh, t("Refresh metadata"), t("New info and artwork from providers"), run = { bulk.refresh(listOf(id)) }))
    }
    if (item.canDelete == true) {
        val label = when (item.type) {
            BaseItemKind.SERIES -> t("Delete series")
            BaseItemKind.MOVIE -> t("Delete movie")
            BaseItemKind.EPISODE -> t("Delete episode")
            BaseItemKind.SEASON -> t("Delete season")
            BaseItemKind.PLAYLIST -> t("Delete playlist")
            BaseItemKind.BOX_SET -> t("Delete collection")
            else -> t("Delete")
        }
        add(MenuEntry(ManageIcons.Trash, label, deleteSub, danger = true, line = isNotEmpty(), run = { onSheet("delete") }))
    }
}
