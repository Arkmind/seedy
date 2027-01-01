package io.github.arkmind.seedy.core.offline

import io.github.arkmind.seedy.core.browse.Browse
import io.github.arkmind.seedy.core.browse.techBadges
import io.github.arkmind.seedy.core.feature.DetailsViewModel
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** What the Downloads and offline pages show: saved movies and shows, with what was watched or changed on this device. */
object OfflineLibrary {
    /** A show with its saved episodes, in order. */
    data class Show(val series: BaseItemDto, val episodes: List<OfflineEntry>)

    data class View(
        /** Saved and ready, newest first. */
        val movies: List<OfflineEntry> = emptyList(),
        val shows: List<Show> = emptyList(),
        /** Downloading, waiting or paused, in the order they'll come. */
        val coming: List<OfflineEntry> = emptyList(),
        val failed: List<OfflineEntry> = emptyList(),
    ) {
        val empty: Boolean get() = movies.isEmpty() && shows.isEmpty() && coming.isEmpty() && failed.isEmpty()
        val titles: Int get() = movies.size + shows.size
    }

    fun view(entries: List<OfflineEntry>): View {
        val done = entries.filter { it.done }
        val shows = done.filter { it.isEpisode }.groupBy { it.seriesId.orEmpty() }.mapNotNull { (_, eps) ->
            val series = eps.firstNotNullOfOrNull { it.series } ?: return@mapNotNull null
            Show(series, eps.sortedWith(EpisodeOrder))
        }.sortedByDescending { s -> s.episodes.maxOf { it.doneAt } }
        return View(
            movies = done.filter { !it.isEpisode }.sortedByDescending { it.doneAt },
            shows = shows,
            coming = entries.filter { it.state == OfflineState.Queued || it.state == OfflineState.Downloading || it.state == OfflineState.Paused }.sortedWith(QueueOrder),
            failed = entries.filter { it.state == OfflineState.Failed },
        )
    }

    /** Season, then episode number. */
    val EpisodeOrder: Comparator<OfflineEntry> = compareBy({ it.item.parentIndexNumber ?: 0 }, { it.item.indexNumber ?: 0 })

    /** Downloading first, then what someone asked for, then Smart Download's picks, oldest first. */
    val QueueOrder: Comparator<OfflineEntry> = compareBy({ if (it.state == OfflineState.Downloading) 0 else 1 }, { if (it.smart) 1 else 0 }, { it.addedAt })

    /** What was changed on this device about the titles: where they were left, favorites. */
    data class Local(val progress: Map<String, LocalProgress> = emptyMap(), val actions: List<OfflineAction> = emptyList()) {
        fun apply(item: BaseItemDto): BaseItemDto = withFavorite(withProgress(item, progress[item.id.toString()]), actions)
    }

    /** [item] with where it was left on this device, when that's newer than what the server said. */
    fun withProgress(item: BaseItemDto, p: LocalProgress?): BaseItemDto {
        if (p == null) return item
        val known = item.userData
        val serverAt = known?.lastPlayedDate?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0
        if (serverAt > p.at) return item
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(p.at), ZoneId.systemDefault())
        val runtime = item.runTimeTicks ?: 0
        val data = (known ?: emptyData(item)).copy(
            playbackPositionTicks = if (p.played) 0 else p.positionTicks,
            played = p.played,
            playedPercentage = if (runtime > 0 && !p.played) p.positionTicks * 100.0 / runtime else null,
            lastPlayedDate = at,
        )
        return item.copy(userData = data)
    }

    private fun withFavorite(item: BaseItemDto, actions: List<OfflineAction>): BaseItemDto {
        val a = actions.lastOrNull { it.kind == "favorite" && it.itemId == item.id.toString() } ?: return item
        return item.copy(userData = (item.userData ?: emptyData(item)).copy(isFavorite = a.on))
    }

    private fun emptyData(item: BaseItemDto) = UserItemDataDto(playbackPositionTicks = 0, playCount = 0, isFavorite = false, played = false, key = "", itemId = item.id)

    /** The saved episode after [item] in its show, for Next and Up next without the server. */
    fun nextEpisode(entries: List<OfflineEntry>, item: BaseItemDto): OfflineEntry? {
        if (item.type != BaseItemKind.EPISODE) return null
        val eps = entries.filter { it.done && it.isEpisode && it.item.seriesId == item.seriesId }.sortedWith(EpisodeOrder)
        val i = eps.indexOfFirst { it.itemId == item.id.toString() }
        return if (i >= 0) eps.getOrNull(i + 1) else null
    }

    /**
     * A title's page built from what's saved (the details pages draw it): a movie, or a show with the seasons and
     * episodes known when they were saved (episodes not on the device are drawn faded). Null when nothing of it is saved.
     */
    fun details(entries: List<OfflineEntry>, show: (String) -> OfflineShow?, local: Local, id: UUID, selected: UUID? = null): DetailsViewModel.State? {
        val sid = id.toString()
        val own = entries.firstOrNull { it.itemId == sid && it.state != OfflineState.Failed }
        if (own != null && !own.isEpisode) {
            if (!own.done) return null
            val item = local.apply(own.item)
            return DetailsViewModel.State(item = item, loading = false, target = target(listOf(item)), badges = techBadges(item))
        }
        // An episode opens its show.
        val seriesId = own?.item?.seriesId?.toString() ?: sid
        val saved = entries.filter { it.done && it.isEpisode && it.seriesId == seriesId }.sortedWith(EpisodeOrder)
        if (saved.isEmpty()) return null
        val known = show(seriesId)
        val series = local.apply(known?.series ?: saved.firstNotNullOfOrNull { it.series } ?: return null)
        val savedSeasons = saved.mapNotNull { it.season }.distinctBy { it.id }
        val seasons = (known?.seasons?.takeIf { it.isNotEmpty() } ?: savedSeasons)
            .sortedBy { s -> (s.indexNumber ?: 0).let { if (it == 0) Int.MAX_VALUE else it } }
        val playable = saved.map { local.apply(it.item) }
        val pick = selected?.takeIf { s -> seasons.any { it.id == s } }
            ?: target(playable)?.item?.seasonId?.takeIf { s -> seasons.any { it.id == s } }
            ?: savedSeasons.firstOrNull()?.id ?: seasons.firstOrNull()?.id
        val savedIds = saved.map { it.itemId }.toSet()
        val listed = known?.episodes?.get(pick.toString())?.map { e -> if (e.id.toString() in savedIds) playable.first { it.id == e.id } else local.apply(e) }
        return DetailsViewModel.State(
            item = series,
            loading = false,
            seasons = seasons,
            selected = pick,
            episodes = listed ?: playable.filter { it.seasonId == pick },
            episodesFor = pick,
            target = target(playable),
        )
    }

    /** What Play starts among saved titles: the one in progress, else the first not watched, else the first. */
    private fun target(items: List<BaseItemDto>): Browse.Target? {
        items.firstOrNull { (it.userData?.playbackPositionTicks ?: 0) > 0 }?.let { return Browse.Target(it, true) }
        items.firstOrNull { it.userData?.played != true }?.let { return Browse.Target(it, false) }
        return items.firstOrNull()?.let { Browse.Target(it, resume = false, first = true) }
    }
}
