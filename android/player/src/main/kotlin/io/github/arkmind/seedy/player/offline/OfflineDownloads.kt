package io.github.arkmind.seedy.player.offline

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadRequest
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.browse.Browse
import io.github.arkmind.seedy.core.data.DevicePrefs
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineFont
import io.github.arkmind.seedy.core.offline.OfflineIndex
import io.github.arkmind.seedy.core.offline.OfflineShow
import io.github.arkmind.seedy.core.offline.OfflineState
import io.github.arkmind.seedy.core.offline.OfflineSubtitle
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.core.session.serverBase
import io.github.arkmind.seedy.core.session.withApiKey
import io.github.arkmind.seedy.core.watchlist.WatchlistApi
import io.github.arkmind.seedy.player.CapabilitiesCache
import io.github.arkmind.seedy.player.PlaybackProblem
import io.github.arkmind.seedy.player.ProfileOptions
import io.github.arkmind.seedy.player.Profiles
import io.github.arkmind.seedy.player.Quality
import io.github.arkmind.seedy.player.fileQuery
import io.github.arkmind.seedy.player.isFont
import io.github.arkmind.seedy.player.isStyled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.delete
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.mediaInfoApi
import org.jellyfin.sdk.api.client.extensions.mediaSegmentApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.math.min

/** Settings · Downloads › Download quality: what the server converts to, or the file as it is. */
enum class DownloadQuality(val key: String, val bitrate: Int, val maxWidth: Int?) {
    Saver("saver", 1_500_000, 1280),
    High("high", 3_200_000, 1920),
    Original("original", 0, null),
    ;

    companion object {
        fun of(key: String?): DownloadQuality = entries.firstOrNull { it.key == key } ?: High
    }
}

/**
 * Saving titles for offline viewing: what the server sends (the file when this device plays it as it is, else its
 * conversion), the subtitles, skip segments and pictures that go with it, and taking titles away again.
 */
@OptIn(UnstableApi::class)
object OfflineDownloads {
    /** Original this device can't play as it is: the server converts it at this rate, keeping the picture's size. */
    private const val BEST_BITRATE = 20_000_000

    private fun core(context: Context): SeedyCore = (context.applicationContext as CoreOwner).core

    /** A title's bytes as it would be saved: the file's size for Original, the conversion's rate times its length otherwise. */
    fun bytes(item: BaseItemDto, quality: DownloadQuality): Long {
        val source = item.mediaSources?.firstOrNull()
        return when (quality) {
            DownloadQuality.Original -> source?.size?.takeIf { it > 0 } ?: converted(item, BEST_BITRATE)
            else -> converted(item, quality.bitrate)
        }
    }

    /** A conversion's bytes at [bitrate] (never more than the file's own rate). */
    private fun converted(item: BaseItemDto, bitrate: Int): Long {
        val source = item.mediaSources?.firstOrNull()
        val seconds = (item.runTimeTicks ?: source?.runTimeTicks)?.let { it / 10_000_000.0 }
            ?: if (item.type == BaseItemKind.EPISODE) 45 * 60.0 else 110 * 60.0
        val rate = source?.bitrate?.takeIf { it > 0 } ?: bitrate
        return (min(bitrate, rate) * seconds / 8).toLong()
    }

    /** The titles with what [bytes] needs (their files' sizes and rates). */
    suspend fun withSources(session: UserSession, items: List<BaseItemDto>): List<BaseItemDto> {
        val missing = items.filter { it.mediaSources.isNullOrEmpty() }
        if (missing.isEmpty()) return items
        val full = withContext(Dispatchers.IO) {
            missing.chunked(50).flatMap { chunk ->
                runCatching {
                    session.api.libraryApi.getItems(
                        userId = session.userId, ids = chunk.map { it.id }, fields = listOf(ItemFields.MEDIA_SOURCES),
                        enableImageTypes = emptyList(), enableTotalRecordCount = false,
                    ).content.items
                }.getOrDefault(emptyList())
            }.associateBy { it.id }
        }
        return items.map { full[it.id] ?: it }
    }

    /** "4K HDR", "1080p", "720p": the file's picture, for the sheet's Original line. */
    /** The picture [q] keeps of [item]: its cap, or the source's own height when that's lower ("720p"). */
    fun keptResolution(item: BaseItemDto?, q: DownloadQuality): String {
        val cap = if (q == DownloadQuality.Saver) 720 else 1080
        val v = item?.mediaSources?.firstOrNull()?.mediaStreams?.firstOrNull { it.type == MediaStreamType.VIDEO }
        val w = v?.width ?: 0
        val h = v?.height ?: 0
        val source = when {
            w >= 1800 || h >= 1000 -> 1080
            w >= 1200 || h >= 700 -> 720
            h > 0 -> h
            else -> cap
        }
        return "${minOf(source, cap)}p"
    }

    fun pictureLabel(item: BaseItemDto?): String? {
        val v = item?.mediaSources?.firstOrNull()?.mediaStreams?.firstOrNull { it.type == MediaStreamType.VIDEO } ?: return null
        val w = v.width ?: 0
        val h = v.height ?: 0
        val res = when {
            w >= 3200 || h >= 1800 -> "4K"
            w >= 1800 || h >= 1000 -> "1080p"
            w >= 1200 || h >= 700 -> "720p"
            h > 0 -> "${h}p"
            else -> return null
        }
        val range = v.videoRangeType?.serialName.orEmpty()
        val hdr = when {
            range.startsWith("DOVI") -> " Dolby Vision"
            range.startsWith("HDR10") || range == "HLG" -> " HDR"
            else -> ""
        }
        return res + hdr
    }

    /**
     * Saves [items] (movies and episodes) for [session]'s profile. Titles already saved are left as they are, ones
     * that failed are tried again. Returns how many were added.
     */
    suspend fun add(
        context: Context,
        session: UserSession,
        items: List<BaseItemDto>,
        quality: DownloadQuality,
        smart: Boolean = false,
        reasons: Map<UUID, String> = emptyMap(),
    ): Int = withContext(Dispatchers.IO) {
        val core = core(context)
        val index = core.offline
        index.load()
        val key = OfflineSync.keyOf(session)
        val browse = Browse(session)
        val parents = mutableMapOf<UUID, BaseItemDto?>()
        suspend fun parent(id: UUID?): BaseItemDto? = id?.let { parents.getOrPut(it) { runCatching { browse.item(it) }.getOrNull() } }
        var added = 0
        val shows = mutableSetOf<UUID>()
        for (wanted in items) {
            if (wanted.type != BaseItemKind.MOVIE && wanted.type != BaseItemKind.EPISODE && wanted.type != BaseItemKind.VIDEO) continue
            val old = index.entry(key, wanted.id)
            if (old != null && old.state != OfflineState.Failed) continue
            val item = runCatching { browse.item(wanted.id) }.getOrNull() ?: continue
            val plan = runCatching { plan(context, session, item, quality) }.getOrNull() ?: continue
            val downloadId = key.downloadId(item.id.toString())
            val series = if (item.type == BaseItemKind.EPISODE) parent(item.seriesId) else null
            val season = if (item.type == BaseItemKind.EPISODE) parent(item.seasonId) else null
            val entry = OfflineEntry(
                itemId = item.id.toString(), item = item, series = series, season = season, downloadId = downloadId,
                quality = quality.key, hls = plan.hls, source = plan.source, audioIndex = plan.audioIndex,
                size = plan.size, state = OfflineState.Queued, smart = smart && old?.smart != false,
                reason = if (smart) reasons[item.id] else null, addedAt = System.currentTimeMillis(),
            )
            index.update(key) { list -> list.filter { it.itemId != entry.itemId } + entry }
            val request = DownloadRequest.Builder(downloadId, Uri.parse(plan.url))
                .setMimeType(if (plan.hls) MimeTypes.APPLICATION_M3U8 else null)
                .setCustomCacheKey(if (plan.hls) null else downloadId)
                .setData(plan.playSessionId?.toByteArray())
                .build()
            withContext(Dispatchers.Main) {
                val engine = OfflineEngine.get(context)
                if (old != null) engine.remove(downloadId)
                engine.add(request)
            }
            added++
            extras(session, index, key, entry)
            item.seriesId?.takeIf { item.type == BaseItemKind.EPISODE }?.let { shows += it }
        }
        for (id in shows) saveShow(session, index, key, id)
        if (added > 0) saveProfile(session, index, key)
        added
    }

    /** A failed title, asked for again (with a fresh address: the old one may carry a token that's gone). */
    suspend fun retry(context: Context, session: UserSession, entry: OfflineEntry) {
        add(context, session, listOf(entry.item), DownloadQuality.of(entry.quality), entry.smart, entry.reason?.let { mapOf(entry.id to it) } ?: emptyMap())
    }

    /** Takes titles off the device: their videos, subtitles and pictures. */
    suspend fun remove(context: Context, key: OfflineIndex.Key, itemIds: Set<String>) {
        if (itemIds.isEmpty()) return
        val index = core(context).offline
        val ids = index.list(key).filter { it.itemId in itemIds }.map { it.downloadId }
        withContext(Dispatchers.Main) { OfflineEngine.get(context).let { e -> ids.forEach(e::remove) } }
        index.remove(key, itemIds)
        index.pruneShows(key)
    }

    /** Settings › Delete all downloads: every profile's. */
    suspend fun removeAll(context: Context) {
        withContext(Dispatchers.Main) { OfflineEngine.get(context).removeAll() }
        core(context).offline.clearAll()
        DownloadWork.stop(context)
    }

    /** A title finished downloading: the server can stop converting it. */
    internal suspend fun finished(core: SeedyCore, key: OfflineIndex.Key, entry: OfflineEntry, playSessionId: String?) {
        if (!entry.hls || playSessionId == null) return
        val session = (core.sessions.state.value as? io.github.arkmind.seedy.core.session.SessionState.SignedIn)?.session ?: return
        if (OfflineSync.keyOf(session) != key) return
        runCatching {
            withContext(Dispatchers.IO) {
                session.api.delete<Unit>("/Videos/ActiveEncodings", queryParameters = mapOf("deviceId" to session.account.deviceId, "playSessionId" to playSessionId))
            }
        }
    }

    private class Planned(val url: String, val hls: Boolean, val source: MediaSourceInfo, val audioIndex: Int?, val size: Long, val playSessionId: String?)

    /** Asks the server how this device gets [item]: the file as it is for Original (when it plays here), else HLS. */
    private suspend fun plan(context: Context, session: UserSession, item: BaseItemDto, quality: DownloadQuality): Planned {
        val caps = CapabilitiesCache.get(context)
        val device = DevicePrefs.get(context).current
        val base = ProfileOptions(
            maxAudioChannels = device.audioChannels, pictureSubtitles = device.pictureSubtitles, burnIn = device.burnIn,
            hevc = device.hevc, av1 = device.av1, hdr = device.hdr, dts = device.dts, truehd = device.truehd, mkv = device.mkv,
        )
        val api = session.api
        val msId = item.mediaSources?.firstOrNull()?.id ?: item.id.toString()
        val video = item.mediaSources?.firstOrNull { it.id == msId }?.mediaStreams?.firstOrNull { it.type == MediaStreamType.VIDEO }
        if (quality == DownloadQuality.Original) {
            val info = api.mediaInfoApi.getPostedPlaybackInfo(
                item.id,
                PlaybackInfoDto(
                    userId = session.userId, maxStreamingBitrate = Quality.Auto.bitrate, mediaSourceId = msId,
                    deviceProfile = Profiles.build(caps, Quality.Auto.bitrate, base, video),
                    enableDirectPlay = true, enableDirectStream = false, enableTranscoding = false, autoOpenLiveStream = false,
                ),
            ).content
            val source = info.mediaSources.firstOrNull { it.id == msId } ?: info.mediaSources.firstOrNull()
            if (info.errorCode == null && source != null && source.supportsDirectPlay) {
                val container = (source.container ?: "mp4").substringBefore(',')
                return Planned(
                    url = "${api.serverBase}/Videos/${item.id}/stream.$container?${session.fileQuery(source, null)}",
                    hls = false, source = source, audioIndex = source.defaultAudioStreamIndex,
                    size = source.size?.takeIf { it > 0 } ?: bytes(item, quality), playSessionId = null,
                )
            }
        }
        val bitrate = if (quality == DownloadQuality.Original) BEST_BITRATE else quality.bitrate
        val opts = base.copy(maxWidth = quality.maxWidth, maxAudioChannels = if (quality == DownloadQuality.Original) base.maxAudioChannels else 2)
        val source0 = item.mediaSources?.firstOrNull { it.id == msId }
        val forced = forcedPicture(source0)
        val info = api.mediaInfoApi.getPostedPlaybackInfo(
            item.id,
            PlaybackInfoDto(
                userId = session.userId, maxStreamingBitrate = bitrate, startTimeTicks = 0, mediaSourceId = msId,
                subtitleStreamIndex = forced?.index ?: -1,
                deviceProfile = Profiles.build(caps, bitrate, opts, video),
                enableDirectPlay = false, enableDirectStream = true, enableTranscoding = true,
                allowVideoStreamCopy = true, allowAudioStreamCopy = true, autoOpenLiveStream = false,
                alwaysBurnInSubtitleWhenTranscoding = forced != null,
            ),
        ).content
        info.errorCode?.let { throw PlaybackProblem(it.serialName) }
        val source = info.mediaSources.firstOrNull { it.id == msId } ?: info.mediaSources.firstOrNull() ?: throw PlaybackProblem("NoCompatibleStream")
        val path = source.transcodingUrl ?: throw PlaybackProblem("NoCompatibleStream")
        return Planned(
            url = api.withApiKey(path), hls = true, source = source, audioIndex = source.defaultAudioStreamIndex,
            size = converted(item.copy(mediaSources = item.mediaSources ?: listOf(source)), bitrate),
            playSessionId = info.playSessionId,
        )
    }

    /** A forced picture subtitle (signs, foreign lines) in the default sound's language: drawn into the conversion. */
    private fun forcedPicture(source: MediaSourceInfo?): MediaStream? {
        val streams = source?.mediaStreams.orEmpty()
        val audio = streams.firstOrNull { it.type == MediaStreamType.AUDIO && it.index == source?.defaultAudioStreamIndex }
            ?: streams.firstOrNull { it.type == MediaStreamType.AUDIO }
        return streams.firstOrNull {
            it.type == MediaStreamType.SUBTITLE && it.isForced && !it.isTextSubtitleStream &&
                (audio?.language == null || it.language == null || it.language == audio.language)
        }
    }

    /**
     * Subtitles (as WebVTT, and styled ones also as they are, with the fonts packed in the video), skip segments and
     * pictures for [entry], saved in its folder.
     */
    private suspend fun extras(session: UserSession, index: OfflineIndex, key: OfflineIndex.Key, entry: OfflineEntry) {
        val api = session.api
        val dir = index.filesDir(key, entry.itemId)
        val source = entry.source
        val subs = textSubtitles(entry)
            .mapNotNull { s ->
                val name = "sub-${s.index}.vtt"
                val url = api.withApiKey("/Videos/${entry.itemId}/${source?.id}/Subtitles/${s.index}/0/Stream.vtt")
                if (fetch(url, File(dir, name))) OfflineSubtitle(s.index, name) else null
            }
        val (styledSubs, fonts) = styled(session, dir, entry, subs)
        val segments = runCatching { api.mediaSegmentApi.getItemSegments(entry.id).content.items }.getOrDefault(emptyList())
        val art = buildMap {
            for ((owner, type, width) in artOf(entry)) {
                val k = "$owner:${type.serialName}"
                if (k in this) continue
                val name = "${owner}_${type.serialName}.jpg"
                val url = api.withApiKey("/Items/$owner/Images/${type.serialName}" + (if (type == ImageType.BACKDROP) "/0" else "") + "?maxWidth=$width&quality=85")
                if (fetch(url, File(dir, name))) put(k, name)
            }
        }
        index.edit(key, entry.itemId) { it.copy(subtitles = styledSubs, segments = segments, art = art, fonts = fonts) }
    }

    /** The text subtitles saved with [entry] (Jellyfin extracts embedded ones; outside links aren't kept). */
    private fun textSubtitles(entry: OfflineEntry): List<MediaStream> = entry.source?.mediaStreams.orEmpty()
        .filter { it.type == MediaStreamType.SUBTITLE && it.isTextSubtitleStream && it.isExternalUrl != true }
        .take(24)

    /**
     * The styled subtitles of [entry] (ASS, SSA) saved as they are next to their WebVTT in [saved], and the fonts packed
     * in the video when one is: libass draws them offline as it does online. Files already there aren't fetched again.
     */
    private fun styled(session: UserSession, dir: File, entry: OfflineEntry, saved: List<OfflineSubtitle>): Pair<List<OfflineSubtitle>, List<OfflineFont>> {
        val api = session.api
        val source = entry.source ?: return saved to emptyList()
        val styled = textSubtitles(entry).filter { it.isStyled }.map { it.index }.toSet()
        val subs = saved.map { sub ->
            if (sub.index !in styled) return@map sub
            val name = "sub-${sub.index}.ass"
            val file = File(dir, name)
            val url = api.withApiKey("/Videos/${entry.itemId}/${source.id}/Subtitles/${sub.index}/0/Stream.ass")
            if (file.exists() || fetch(url, file)) sub.copy(styled = name) else sub
        }
        if (subs.none { it.styled != null }) return subs to emptyList()
        val fonts = source.mediaAttachments.orEmpty().filter(::isFont).mapNotNull { a ->
            val ext = a.fileName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "ttf"
            val name = "font-${a.index}.$ext"
            val file = File(dir, name)
            val url = api.withApiKey("/Videos/${entry.itemId}/${source.id}/Attachments/${a.index}")
            if (file.exists() || fetch(url, file)) OfflineFont(a.fileName ?: name, name) else null
        }
        return subs to fonts
    }

    /** Titles saved before styled subtitles were kept get their scripts and fonts (while the server answers). */
    suspend fun styledSubtitles(core: SeedyCore, session: UserSession) {
        val index = core.offline
        index.load()
        val key = OfflineSync.keyOf(session)
        for (entry in index.list(key).filter { it.done }) {
            val styled = textSubtitles(entry).filter { it.isStyled }.map { it.index }.toSet()
            val missing = entry.subtitles.any { it.index in styled && it.styled == null }
            val fontsMissing = styled.isNotEmpty() && entry.fonts.isEmpty() && entry.source?.mediaAttachments.orEmpty().any(::isFont)
            if (!missing && !fontsMissing) continue
            val (subs, fonts) = withContext(Dispatchers.IO) { styled(session, index.filesDir(key, entry.itemId), entry, entry.subtitles) }
            index.edit(key, entry.itemId) { it.copy(subtitles = subs, fonts = fonts) }
        }
    }

    /** The pictures the offline pages draw for [entry]: its own, its show's and season's (ids as Images asks for them). */
    private fun artOf(entry: OfflineEntry): List<Triple<UUID, ImageType, Int>> = buildList {
        fun own(item: BaseItemDto?) {
            item ?: return
            item.imageTags?.let { tags ->
                if (ImageType.PRIMARY in tags) add(Triple(item.id, ImageType.PRIMARY, if (item.type == BaseItemKind.EPISODE) 800 else 600))
                if (ImageType.THUMB in tags) add(Triple(item.id, ImageType.THUMB, 800))
                if (ImageType.LOGO in tags) add(Triple(item.id, ImageType.LOGO, 600))
            }
            if (!item.backdropImageTags.isNullOrEmpty()) add(Triple(item.id, ImageType.BACKDROP, 1600))
        }
        val item = entry.item
        own(item)
        own(entry.series)
        own(entry.season)
        item.parentThumbItemId?.takeIf { item.parentThumbImageTag != null }?.let { add(Triple(it, ImageType.THUMB, 800)) }
        item.parentBackdropItemId?.takeIf { !item.parentBackdropImageTags.isNullOrEmpty() }?.let { add(Triple(it, ImageType.BACKDROP, 1600)) }
        item.parentLogoItemId?.takeIf { item.parentLogoImageTag != null }?.let { add(Triple(it, ImageType.LOGO, 600)) }
        item.seriesId?.takeIf { item.seriesPrimaryImageTag != null }?.let { add(Triple(it, ImageType.PRIMARY, 600)) }
    }

    /**
     * The show's seasons and episodes, for its offline page (every episode, saved or not), with a small picture of each
     * episode so the ones not saved still show theirs offline (pictures already there are kept).
     */
    private suspend fun saveShow(session: UserSession, index: OfflineIndex, key: OfflineIndex.Key, seriesId: UUID) = withContext(Dispatchers.IO) {
        val browse = Browse(session)
        val series = runCatching { browse.item(seriesId) }.getOrNull() ?: return@withContext
        val seasons = runCatching { browse.seasons(seriesId) }.getOrDefault(emptyList())
        val episodes = runCatching { browse.episodes(seriesId, null) }.getOrDefault(emptyList())
        val old = index.show(key, seriesId.toString())?.art.orEmpty()
        val dir = index.showDir(key, seriesId.toString())
        val art = buildMap {
            for (ep in episodes) {
                if (ImageType.PRIMARY !in ep.imageTags.orEmpty()) continue
                val k = "${ep.id}:${ImageType.PRIMARY.serialName}"
                val name = "${ep.id}.jpg"
                val file = File(dir, name)
                if ((old[k] == name && file.exists()) || fetch(session.api.withApiKey("/Items/${ep.id}/Images/Primary?maxWidth=400&quality=80"), file)) put(k, name)
            }
        }
        index.saveShow(key, OfflineShow(series, seasons, episodes.groupBy { it.seasonId?.toString().orEmpty() }, art))
    }

    /** Shows saved before their episodes' pictures came along get them (while the server answers). */
    suspend fun showArt(core: SeedyCore, session: UserSession) {
        val index = core.offline
        index.load()
        val key = OfflineSync.keyOf(session)
        val series = index.list(key).filter { it.done && it.isEpisode }.mapNotNull { it.item.seriesId }.distinct()
        for (id in series) {
            val show = index.show(key, id.toString())
            val pictures = show?.episodes?.values?.flatten()?.any { ImageType.PRIMARY in it.imageTags.orEmpty() } != false
            if (show?.art.isNullOrEmpty() && pictures) saveShow(session, index, key, id)
        }
    }

    /** The profile as it is now, so Seedy can open it without the server. */
    private suspend fun saveProfile(session: UserSession, index: OfflineIndex, key: OfflineIndex.Key) {
        val watchlist = if (session.seedy?.watchlist == true) runCatching { WatchlistApi(session.api).keys().itemIds }.getOrNull() else null
        index.saveProfile(key, session.user, session.seedy, watchlist)
    }

    /** Saves [url] to [file]; false when the server had nothing (or didn't answer). */
    private fun fetch(url: String, file: File): Boolean = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode !in 200..299) return@runCatching false
            val tmp = File(file.parentFile, file.name + ".part")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(file)
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)
}
