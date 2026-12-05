package io.github.arkmind.seedy.core.seedy

import io.github.arkmind.seedy.core.i18n.t
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import org.jellyfin.sdk.model.api.BaseItemDto

/** The /Seedy API levels this app can read (the plugin's ConfigMapper.ApiLevel). */
val SupportedSeedyApi = 1..1

/** GET /Seedy/Client (anonymous): branding, the plugin version and its API level. */
@Serializable
data class SeedyClient(
    val name: String = "Seedy",
    val accent: String = "#ff9fff",
    val hasLogo: Boolean = false,
    val logoVersion: String = "0",
    val signInBackground: String = "backdrops",
    val version: String? = null,
    val api: Int = 0,
)

/** GET /Seedy/Me: what this person can use, their profile settings and the admin's home rows. */
@Serializable
data class SeedyMe(
    val isAdmin: Boolean = false,
    val branding: SeedyClient = SeedyClient(),
    val prefs: UserPrefs = UserPrefs(),
    /** The admin's playback defaults (Seedy admin · Branding & playback), for settings the person hasn't changed. */
    val defaults: PlaybackPrefs = PlaybackPrefs(),
    val requests: RequestsFeatures = RequestsFeatures(),
    /** Music and book requests (Lidarr, Shelfarr, Librarr…): null on servers without them. */
    val media: io.github.arkmind.seedy.core.mediarequests.MediaFeatures? = null,
    val historyEnabled: Boolean = false,
    val homeRows: List<HomeRowSetting> = emptyList(),
    val pluginVersion: String = "",
    /** The plugin keeps watchlists (/Seedy/Me/Watchlist); older plugins leave it out. */
    val watchlist: Boolean = false,
)

@Serializable
data class UserPrefs(
    val playback: PlaybackPrefs = PlaybackPrefs(),
    val subtitles: SubtitlePrefs = SubtitlePrefs(),
    val adaptRowOrder: Boolean = true,
    val hiddenRows: List<String> = emptyList(),
    val hiddenSeeds: List<String> = emptyList(),
    val rowOrder: String = "auto",
    /** The person's own Home rows ("My order"): shown or not, how many, pinned where they put it. */
    val rows: List<HomeRowPref> = emptyList(),
    val privacy: PrivacyPrefs = PrivacyPrefs(),
    val notifyRequests: Boolean = true,
    /** Namespaced settings shared with the web app, e.g. "display.language", "home.episodeImages". */
    val custom: Map<String, JsonElement> = emptyMap(),
)

@Serializable
data class HomeRowPref(val kind: String, val enabled: Boolean = true, val count: Int? = null, val pinned: Boolean = false)

/** Settings · Profile › Privacy: what Seedy learns from this person's plays. */
@Serializable
data class PrivacyPrefs(val personalRecs: Boolean = true, val countInTop10: Boolean = true)

/** GET /Seedy/Me/Password: when the password last changed, when the server's activity log still knows. */
@Serializable
data class PasswordState(val changedAt: String? = null)

/** GET /Seedy/Me/Devices: everywhere the person is signed in, this device included. */
@Serializable
data class MyDevices(val devices: List<MyDevice> = emptyList())

/** One sign-in; [network] is "home", "away" or null when the address is unknown, dates are UTC. */
@Serializable
data class MyDevice(
    val id: String = "",
    val name: String = "",
    val reportedName: String = "",
    val appName: String = "",
    val appVersion: String = "",
    val signedInAt: String? = null,
    val firstSeenAt: String? = null,
    val lastActiveAt: String? = null,
    val ip: String? = null,
    val network: String? = null,
    val current: Boolean = false,
    val active: Boolean = false,
    val isNew: Boolean = false,
    val playing: MyDevicePlaying? = null,
)

/** What a device plays; [title] is the series for an episode. */
@Serializable
data class MyDevicePlaying(val itemId: String = "", val title: String = "", val type: String = "", val season: Int? = null, val episode: Int? = null, val paused: Boolean = false)

@Serializable
data class SignedOut(val signedOut: Int = 0)

/** The person's own Seerr account, as their settings show it; [linkedBy] is "jellyfin" or "manual". */
@Serializable
data class SeerrAccountRef(val name: String = "", val linkedBy: String = "jellyfin")

@Serializable
internal data class MyRequests(val open: Int = 0)

/** Settings · Playback: skips are "button", "auto" or "off"; maxQuality "auto", "4k", "1080p" or "720p". */
@Serializable
data class PlaybackPrefs(
    val skipIntro: String = "button",
    val skipRecap: String = "button",
    val skipCredits: String = "button",
    val autoPlayNext: Boolean = true,
    val upNextSeconds: Int = 15,
    val moviePicksSeconds: Int = 15,
    val seekBackSeconds: Int = 10,
    val seekForwardSeconds: Int = 30,
    val pauseScreenSeconds: Int = 10,
    val maxQuality: String = "auto",
)

/** Settings · Subtitles: size "S", "M", "L" or "XL"; lift raises them above the controls. */
@Serializable
data class SubtitlePrefs(val size: String = "M", val lift: Boolean = true)

@Serializable
data class RequestsFeatures(
    val connected: Boolean = false,
    val discover: Boolean = false,
    val upcomingMovies: Boolean = false,
    val requestButtons: Boolean = false,
    val requestInSearch: Boolean = false,
    val canRequest: Boolean = false,
    val allow4k: Boolean = false,
    val seerrUrl: String? = null,
    val account: SeerrAccountRef? = null,
)

@Serializable
data class HomeRowSetting(val kind: String, val enabled: Boolean = true, val count: Int? = null)

/** One row of the home screen, as Seedy orders it for this person. The app loads its titles from Jellyfin. */
@Serializable
data class HomeRow(
    val id: String,
    val kind: String,
    val title: String? = null,
    val seedId: String? = null,
    val seedName: String? = null,
    val genre: String? = null,
    val libraryId: String? = null,
    val libraryName: String? = null,
    val collectionType: String? = null,
    val collectionId: String? = null,
)

@Serializable
internal data class HomeRows(val rows: List<HomeRow> = emptyList())

/**
 * A title for the hero: [reason] is why it's there, in English for t() ("New episodes", "Recommended for you"…);
 * [because] is the recent watch a recommendation is like; [play] is what Play starts.
 */
@Serializable
data class FeaturedEntry(val item: BaseItemDto, val reason: String = "", val because: String? = null, val play: BaseItemDto? = null) {
    /** The hero's line above the title: "Because you watched Dune", or the reason. */
    val reasonText: String get() = because?.let { t("Because you watched {title}", "title" to it) } ?: t(reason)
}

@Serializable
data class Top10(val items: List<Top10Entry> = emptyList(), val quiet: Boolean = false)

@Serializable
data class Top10Entry(val item: BaseItemDto, val profiles: Int = 0, val plays: Int = 0)

/** The logo uploaded in Seedy admin · Branding, versioned so a new upload shows at once; null when there's none. */
fun SeedyClient.logoUrl(address: String): String? =
    if (hasLogo) "${address.trimEnd('/')}/Seedy/Client/Logo?v=$logoVersion" else null
