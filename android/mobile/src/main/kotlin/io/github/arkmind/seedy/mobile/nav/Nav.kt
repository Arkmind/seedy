package io.github.arkmind.seedy.mobile.nav

import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.arkmind.seedy.core.audio.isAudioItem
import io.github.arkmind.seedy.core.mediarequests.MusicRow
import io.github.arkmind.seedy.core.photos.PhotoQueue
import io.github.arkmind.seedy.core.requests.TitlesKind
import io.github.arkmind.seedy.mobile.parts.Tab
import io.github.arkmind.seedy.player.audio.AudioEngine
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.MediaType
import java.util.UUID

/** The pages the phone app opens over its tabs. */
sealed interface Route {
    data class Details(val id: UUID) : Route
    data class Library(val id: UUID) : Route
    data object Search : Route
    data object LiveTv : Route
    data object Settings : Route
    /** A settings page: "profile", "home", "playback", "subtitles", "display", "gestures", "about"… */
    data class SettingsPage(val page: String) : Route
    /** Board "Android · Downloads": what's saved on this phone and what's downloading. */
    data object Downloads : Route
    /** Viewing history (web History board, built with the settings kit). */
    data object History : Route
    /** Favorites as a page, from the account menu, when the Watchlist has their tab. */
    data object Favorites : Route
    /**
     * [startTicks] starts there instead of where the person left off (0: from the beginning); [maxBitrate] is the
     * quality picked on the mobile data prompt for this video.
     */
    data class Player(val id: UUID, val startTicks: Long? = null, val maxBitrate: Int? = null) : Route
    /** A title that's on Seerr but not on the server (search, Discover…). */
    data class SeerrTitle(val mediaType: String, val tmdbId: Int) : Route
    /** A Discover row's "See all" (a [TitlesKind] key). */
    data class SeerrTitles(val kind: String) : Route
    /** A server page for admins: "server" (the hub), "users", "user" (with [id]), "libraries", "playback"… */
    data class Admin(val page: String, val id: String? = null) : Route
    /** A music library (board "Android · Music"): Home, Albums, Artists, Playlists, Songs. */
    data class Music(val id: UUID) : Route
    /** An album or a playlist (board "Android · Album"). */
    data class Album(val id: UUID) : Route
    /** Board "Android · Artist". */
    data class Artist(val id: UUID) : Route
    /** The full-screen music player (board "Android · Now playing"). */
    data object NowPlaying : Route
    /** A books library (board "Android · Books"): All, Ebooks, Audiobooks, Comics, Series; [view] and [focus] open a series or author. */
    data class Books(val id: UUID, val view: String? = null, val focus: String? = null) : Route
    /** A book or an audiobook (board "Android · Book details"). */
    data class Book(val id: UUID) : Route
    /** The reader (board "Android · Reader"): EPUB, comics, PDF; [percent] opens at that share of the book (from the audiobook). */
    data class Reader(val id: UUID, val percent: Double? = null) : Route
    /** The full-screen audiobook player (board "Android · Audiobook"). */
    data object AudiobookPlayer : Route
    /** A photos library, a Home videos and photos one (the web's Photos · Timeline board): Timeline, Folders, Videos, Favorites, Cameras. */
    data class Photos(val id: UUID) : Route
    /** A folder of photos (the web's Photos · Folder board); [photo] opens the viewer on that photo. */
    data class PhotoFolder(val id: UUID, val photo: UUID? = null) : Route
    /** The photo viewer over the list the page handed it ([PhotoQueue]); [play] starts the slideshow. */
    data class PhotoViewer(val id: UUID, val play: Boolean = false) : Route
    /** Music or book requests' search: MusicBrainz artists and albums, or books. */
    data class MediaRequestsSearch(val music: Boolean) : Route
    /** A music or books Discover row's "See all" (a [MusicRow] or BookRow key). */
    data class MediaRequestsRow(val music: Boolean, val row: String) : Route
    /** The phone as a remote for the screens picked in "Control a screen" (boards "Android · Remote for a TV / computer"). */
    data object Remote : Route
    /** Seedy Wrapped for [year] (boards "Seedy Wrapped · 1–9"), full screen. */
    data class Wrapped(val year: Int) : Route
}

/** Moves between pages; every screen reaches it through [LocalMobileNav]. */
class MobileNav(private val stack: SnapshotStateList<Any>, private val selectTab: (Tab) -> Unit = {}) {
    /** Back to the tabs, on [tab] (the tab bar under a page). */
    fun toTab(tab: Tab) {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        selectTab(tab)
    }

    fun go(route: Route) {
        if (route is Route.Player) {
            if (beforePlay?.invoke(route) == true) return
            // A player still under other pages makes way for the new one, which stops it.
            stack.removeAll { it is Route.Player }
        }
        stack.add(route)
    }

    /** Set by the shell: Settings · Playback › Ask before using mobile data; true when it asks instead of playing. */
    var beforePlay: ((Route.Player) -> Boolean)? = null

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** The remote, on top (once). */
    fun showRemote() {
        if (stack.lastOrNull() != Route.Remote) stack.add(Route.Remote)
    }

    /**
     * Opens a title where it belongs: an episode opens its show, a library or folder its grid (music and books their own
     * pages), a channel plays, a song its album, a book or audiobook its page.
     */
    fun open(item: BaseItemDto) = when (item.type) {
        BaseItemKind.EPISODE, BaseItemKind.SEASON -> go(Route.Details(item.seriesId ?: item.id))
        BaseItemKind.COLLECTION_FOLDER, BaseItemKind.USER_VIEW -> openLibrary(item)
        BaseItemKind.FOLDER -> go(Route.Library(item.id))
        BaseItemKind.TV_CHANNEL -> go(Route.Player(item.id))
        BaseItemKind.MUSIC_ALBUM -> go(Route.Album(item.id))
        BaseItemKind.PLAYLIST -> if (item.mediaType == MediaType.AUDIO) go(Route.Album(item.id)) else go(Route.Details(item.id))
        BaseItemKind.MUSIC_ARTIST -> go(Route.Artist(item.id))
        BaseItemKind.AUDIO -> item.albumId?.let { go(Route.Album(it)) } ?: Unit
        BaseItemKind.BOOK, BaseItemKind.AUDIO_BOOK -> go(Route.Book(item.id))
        BaseItemKind.PHOTO_ALBUM -> go(Route.PhotoFolder(item.id))
        // A photo opens in its folder's viewer.
        BaseItemKind.PHOTO -> (item.albumId ?: item.parentId)?.let { go(Route.PhotoFolder(it, item.id)) } ?: go(Route.Details(item.id))
        else -> go(Route.Details(item.id))
    }

    /** A library's page: music, books and photos have their own, Live TV its guide, the rest the grid. */
    fun openLibrary(view: BaseItemDto) = when (view.collectionType) {
        CollectionType.MUSIC -> go(Route.Music(view.id))
        CollectionType.BOOKS -> go(Route.Books(view.id))
        CollectionType.LIVETV -> go(Route.LiveTv)
        CollectionType.HOMEVIDEOS, CollectionType.PHOTOS -> go(Route.Photos(view.id))
        else -> go(Route.Library(view.id))
    }

    /** "Play": songs, albums, artists and audiobooks go to the audio player (its mini bar), everything else to the video one. */
    fun play(item: BaseItemDto) {
        val audio = audio
        if (audio != null && isAudioItem(item)) audio.playItem(item) else go(Route.Player(item.id))
    }

    /** Play from the beginning, not where the person left off ("Play again", "Start over"). */
    fun playFromStart(item: BaseItemDto) = go(Route.Player(item.id, startTicks = 0))

    /** The app's audio player, set by the shell. */
    var audio: AudioEngine? = null
}

val LocalMobileNav = staticCompositionLocalOf<MobileNav> { error("No phone navigation here") }
