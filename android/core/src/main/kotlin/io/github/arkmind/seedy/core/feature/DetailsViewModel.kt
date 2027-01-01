package io.github.arkmind.seedy.core.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.browse.Browse
import io.github.arkmind.seedy.core.browse.Downloads
import io.github.arkmind.seedy.core.browse.ItemMarks
import io.github.arkmind.seedy.core.browse.ItemsQuery
import io.github.arkmind.seedy.core.browse.marked
import io.github.arkmind.seedy.core.browse.techBadges
import io.github.arkmind.seedy.core.format.blankUserData
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.isVirtual
import io.github.arkmind.seedy.core.format.parseDay
import io.github.arkmind.seedy.core.format.uuidOf
import io.github.arkmind.seedy.core.format.yearRange
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.seedy.SeerrApi
import io.github.arkmind.seedy.core.seedy.SeerrDetails
import io.github.arkmind.seedy.core.seedy.canRequest
import io.github.arkmind.seedy.core.session.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

/**
 * A title's page for both screen sets (boards "Android · Series details" and "Android TV · Series details"): the
 * series with its seasons and episodes, what Play starts, the format badges, and the seasons Seerr knows that aren't
 * on the server (Request). Movies are the same page without seasons; collections and people list their titles.
 */
class DetailsViewModel(
    private val session: UserSession,
    private val id: UUID,
    /** The title as the card that opened the page has it, shown until the server's is in. */
    known: BaseItemDto? = null,
) : ViewModel() {
    private val browse = Browse(session)

    /** A season Seerr knows that isn't on the server: a dashed tab that opens the request sheet. */
    data class MissingSeason(val n: Int, val name: String, val year: Int?, val requested: Boolean)

    /** One season tab: a season on the server, or one that's missing. */
    sealed interface SeasonTab {
        val number: Int

        data class OnServer(val season: BaseItemDto) : SeasonTab {
            override val number: Int get() = season.indexNumber ?: 0
        }

        data class Missing(val season: MissingSeason) : SeasonTab {
            override val number: Int get() = season.n
        }
    }

    /** The seasons the server lacks, and what the "are missing" card says about them. */
    data class Gaps(
        val missing: List<MissingSeason> = emptyList(),
        /** Seasons that can still be requested. */
        val open: List<Int> = emptyList(),
        /** "Seasons 2 and 4 are missing" (phone card). */
        val title: String = "",
        /** "Seasons 2 and 4 aren't on the server" (TV line). */
        val line: String = "",
        /** "Season 4 is announced for 2027", "Season 2 is already requested". */
        val sub: String = "",
        /** Seasons Seerr knows of in all. */
        val total: Int = 0,
    )

    /** What the Trailer button plays: a trailer on the server, or a video to open (YouTube). */
    sealed interface Trailer {
        data class Local(val item: BaseItemDto) : Trailer
        data class Url(val url: String) : Trailer
    }

    data class State(
        val item: BaseItemDto? = null,
        /** [item] is the server's, with all its page shows; false while it's only what a card knew. */
        val whole: Boolean = item != null,
        val loading: Boolean = true,
        /** 404/400: the title isn't there, or this profile can't see it. */
        val missing: Boolean = false,
        val error: Boolean = false,
        /** Regular seasons, then specials; Jellyfin's empty placeholders give way to Seerr's dashed tabs. */
        val seasons: List<BaseItemDto>? = null,
        val selected: UUID? = null,
        val episodes: List<BaseItemDto>? = null,
        /** The season [episodes] belong to (another season's list never shows while one loads). */
        val episodesFor: UUID? = null,
        val target: Browse.Target? = null,
        val badges: List<String> = emptyList(),
        /** [badges] are in, if there are any. */
        val badgesKnown: Boolean = item != null,
        val seerr: SeerrDetails? = null,
        val similar: List<BaseItemDto>? = null,
        /** A collection's titles, a person's filmography. */
        val children: List<BaseItemDto>? = null,
        val hasTrailer: Boolean = false,
        val busy: Boolean = false,
        /** Up to date on a show still airing: its next episode, when the server knows it. */
        val nextToAir: BaseItemDto? = null,
    ) {
        val isSeries: Boolean get() = item?.type == BaseItemKind.SERIES

        /**
         * Everything watched and nothing started again (a show: no episode in progress, nor one after the last
         * rewatched): the main button is "Play again" (from the first episode).
         */
        val again: Boolean
            get() = item?.userData?.played == true && !item.inProgress && (target == null || target.first) &&
                item.type in setOf(BaseItemKind.MOVIE, BaseItemKind.EPISODE, BaseItemKind.VIDEO, BaseItemKind.SERIES)
        val tmdbId: Int get() = item?.providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value?.toIntOrNull() ?: 0

        // From here on, worked out once per state: the pages read these several times each time they draw.

        /** Season numbers with files on the server. */
        val onServer: Set<Int> by lazy(LazyThreadSafetyMode.PUBLICATION) {
            seasons.orEmpty().filter { !it.isVirtual && (it.indexNumber ?: 0) > 0 }.mapNotNull { it.indexNumber }.toSet()
        }

        val gaps: Gaps by lazy(LazyThreadSafetyMode.PUBLICATION) { gapsFor(seasons.orEmpty(), seerr) }

        /** The season tabs: the server's seasons, with Seerr's missing ones in number order (specials last). */
        val tabs: List<SeasonTab> by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val g = gaps.missing
            val away = g.map { it.n }.toSet()
            // Jellyfin's placeholder seasons give way to the dashed tab for the same season.
            val list = seasons.orEmpty().filter { !(it.isVirtual && it.indexNumber in away) }
            if (g.isEmpty()) return@lazy list.map { SeasonTab.OnServer(it) }
            val specials = list.filter { it.indexNumber == 0 }.map { SeasonTab.OnServer(it) }
            val rest = list.filter { it.indexNumber != 0 }.map { SeasonTab.OnServer(it) } + g.map { SeasonTab.Missing(it) }
            rest.sortedBy { it.number } + specials
        }

        val selectedSeason: BaseItemDto? get() = seasons?.firstOrNull { it.id == selected }
        val shownEpisodes: List<BaseItemDto>? get() = episodes?.takeIf { episodesFor == selected }

        /** "4 seasons": Seerr's count when it knows more seasons than the server has. */
        val seasonsLabel: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val regular = seasons.orEmpty().count { (it.indexNumber ?: 1) > 0 && !it.isVirtual }
            val n = maxOf(gaps.total, regular).takeIf { it > 0 } ?: item?.childCount ?: 0
            if (n > 0) tn(n, "{n} season", "{n} seasons") else ""
        }
    }

    private val _state = MutableStateFlow(State(item = known, whole = false, badgesKnown = false, loading = known == null))
    val state: StateFlow<State> = _state.asStateFlow()
    private var episodesJob: Job? = null

    init {
        load()
        // Marks set from a card's menu (More like this, a collection's titles) or on another page.
        viewModelScope.launch {
            session.marks.changes.collect { c ->
                _state.update { s -> s.copy(similar = s.similar?.marked(c.item), children = s.children?.marked(c.item)) }
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            val item = try {
                browse.item(id)
            } catch (e: InvalidStatusException) {
                _state.update { it.copy(item = null, loading = false, missing = e.status == 404 || e.status == 400, error = true) }
                return@launch
            } catch (e: Exception) {
                _state.update { it.copy(item = null, loading = false, error = true) }
                return@launch
            }
            _state.update { it.copy(item = item, whole = true, loading = false, error = false, hasTrailer = (item.localTrailerCount ?: 0) > 0 || !item.remoteTrailers.isNullOrEmpty()) }
            if (!_state.value.hasTrailer && (item.type == BaseItemKind.MOVIE || item.type == BaseItemKind.SERIES)) {
                launch { if (browse.seedyTrailer(item.id) != null) _state.update { it.copy(hasTrailer = true) } }
            }
            when (item.type) {
                BaseItemKind.SERIES -> loadSeries(item)
                BaseItemKind.SEASON -> item.seriesId?.let { sid -> runCatching { browse.item(sid) }.getOrNull() }?.let { series ->
                    // A season's page is its series' page open on that season.
                    picked = true
                    _state.update { it.copy(selected = item.id) }
                    loadSeries(series)
                }
                BaseItemKind.BOX_SET, BaseItemKind.PLAYLIST, BaseItemKind.FOLDER, BaseItemKind.COLLECTION_FOLDER -> loadChildren(item)
                BaseItemKind.PERSON -> loadFilmography(item)
                else -> {
                    launch { val s = runCatching { browse.similar(item.id) }.getOrDefault(emptyList()); _state.update { it.copy(similar = s) } }
                    val streams = if (!item.mediaStreams.isNullOrEmpty() || !item.mediaSources.isNullOrEmpty()) item else runCatching { browse.withStreams(item.id) }.getOrNull()
                    _state.update { it.copy(badges = techBadges(streams), badgesKnown = true) }
                }
            }
        }
    }

    /** The open season's episodes this person may save; null when they couldn't be read. */
    fun seasonFiles(onReady: (season: BaseItemDto, files: List<BaseItemDto>?) -> Unit) {
        val series = _state.value.item ?: return
        val season = _state.value.selectedSeason ?: return
        viewModelScope.launch {
            val eps = runCatching { browse.episodeFiles(series.id, season.id) }.getOrNull()
            onReady(season, eps?.filter { Downloads.isVideoFile(it) && it.canDownload != false })
        }
    }

    private var shown = false

    /**
     * The page is back on screen (from the player, say): watched marks, progress and what Play starts may have
     * changed. The first call (the page opening) does nothing; [load] runs then.
     */
    fun refresh() {
        if (!shown) {
            shown = true
            return
        }
        val item = _state.value.item ?: return
        viewModelScope.launch {
            delay(PlayerCloses)
            if (item.type == BaseItemKind.SERIES) return@launch refreshSeries()
            val fresh = runCatching { browse.item(item.id) }.getOrNull() ?: return@launch
            _state.update { it.copy(item = fresh) }
        }
    }

    private suspend fun loadSeries(series: BaseItemDto) {
        _state.update { it.copy(item = series) }
        val place = viewModelScope.launch {
            val target = browse.seriesTarget(series.id)
            _state.update { it.copy(target = target) }
            pickSeason()
        }
        viewModelScope.launch {
            place.join()
            launch { loadNextToAir() }
            val streams = _state.value.target?.let { runCatching { browse.withStreams(it.item.id) }.getOrNull() }
            _state.update {
                // Its files too: Play has them at hand.
                val target = it.target?.let { p -> if (p.item.id == streams?.id) p.copy(item = p.item.copy(mediaSources = streams.mediaSources, mediaStreams = streams.mediaStreams)) else p }
                it.copy(badges = techBadges(streams), badgesKnown = true, target = target)
            }
        }
        viewModelScope.launch {
            val tmdb = _state.value.tmdbId
            if (session.canRequest && tmdb > 0) {
                val d = runCatching { withContext(Dispatchers.IO) { SeerrApi(session.api).details("tv", tmdb) } }.getOrNull()
                _state.update { it.copy(seerr = d) }
            }
        }
        viewModelScope.launch {
            val s = runCatching { browse.similar(series.id) }.getOrDefault(emptyList())
            _state.update { it.copy(similar = s) }
        }
        val seasons = runCatching { browse.seasons(series.id) }.getOrDefault(emptyList())
        // What Play starts is on its way too: better to open on its season at once than on the first one for a moment.
        if (!picked) withTimeoutOrNull(PlaceWait) { place.join() }
        _state.update { it.copy(seasons = seasons.filter { (it.indexNumber ?: 1) != 0 } + seasons.filter { it.indexNumber == 0 }) }
        pickSeason()
    }

    /** A season was chosen (by the person, or the page opened on one): what Play is in no longer moves it. */
    private var picked = false

    /**
     * The season to open on: the one chosen, the one Play is in, else the first regular season. Runs as the seasons
     * and Play's episode arrive (in either order).
     */
    private fun pickSeason() {
        val s = _state.value
        val list = s.seasons ?: return
        val shown = list.filter { !(it.isVirtual && it.indexNumber in s.gaps.missing.map { m -> m.n }) }
        fun ok(id: UUID?) = id?.takeIf { i -> shown.any { it.id == i } }
        val pick = (if (picked) ok(s.selected) else null)
            ?: ok(s.target?.item?.seasonId)
            ?: ok(s.selected)
            ?: shown.firstOrNull { (it.indexNumber ?: 1) > 0 }?.id
            ?: shown.firstOrNull()?.id
        val onItsWay = pick == s.selected && episodesJob?.isActive == true
        if (pick != null && !onItsWay && (pick != s.selected || s.episodesFor != pick)) open(pick)
    }

    /** The person picked a season. */
    fun selectSeason(seasonId: UUID) {
        picked = true
        open(seasonId)
    }

    private fun open(seasonId: UUID) {
        val series = _state.value.item ?: return
        _state.update { it.copy(selected = seasonId) }
        episodesJob?.cancel()
        episodesJob = viewModelScope.launch {
            val eps = runCatching { browse.episodes(series.id, seasonId) }.getOrNull() ?: return@launch
            _state.update { it.copy(episodes = eps, episodesFor = seasonId) }
        }
    }

    private suspend fun loadChildren(item: BaseItemDto) {
        val q = ItemsQuery(
            parentId = item.id, recursive = false, limit = 300,
            sortBy = if (item.type == BaseItemKind.PLAYLIST) emptyList() else listOf(ItemSortBy.PREMIERE_DATE, ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME),
        )
        val kids = runCatching { browse.items(q).items }.getOrDefault(emptyList())
        _state.update { it.copy(children = kids) }
    }

    private suspend fun loadFilmography(person: BaseItemDto) {
        val q = ItemsQuery(
            personIds = listOf(person.id), includeTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), limit = 200,
            sortBy = listOf(ItemSortBy.PREMIERE_DATE, ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME), sortOrder = SortOrder.DESCENDING,
        )
        val films = runCatching { browse.items(q).items }.getOrDefault(emptyList())
        _state.update { it.copy(children = films) }
    }

    /**
     * What the main button plays: the series' episode, or the title (a collection's first title). Once everything is
     * watched it plays again from the start ([onStart]): a show from its first episode.
     */
    fun play(onPlay: (BaseItemDto) -> Unit, onStart: (BaseItemDto) -> Unit = onPlay) {
        val s = _state.value
        val item = s.item ?: return
        // (Not on the word of the card that opened the page: it may have been started again since.)
        if (s.again && s.whole) {
            if (item.type == BaseItemKind.SERIES) viewModelScope.launch { browse.firstEpisode(item.id)?.let(onStart) } else onStart(item)
            return
        }
        s.target?.let { return onPlay(it.item) }
        viewModelScope.launch { browse.playable(item)?.let(onPlay) }
    }

    /** Up to date on a show still airing: when its next episode comes. */
    private suspend fun loadNextToAir() {
        val s = _state.value
        val item = s.item ?: return
        val next = if (s.isSeries && s.again && item.status != "Ended") runCatching { browse.nextToAir(item.id) }.getOrNull() else null
        _state.update { it.copy(nextToAir = next) }
    }

    fun shuffle(onPlay: (BaseItemDto) -> Unit) {
        val item = _state.value.item ?: return
        viewModelScope.launch {
            val q = when (item.type) {
                BaseItemKind.SERIES -> ItemsQuery(parentId = item.id, includeTypes = listOf(BaseItemKind.EPISODE), isMissing = false)
                else -> ItemsQuery(parentId = item.id, excludeTypes = listOf(BaseItemKind.FOLDER, BaseItemKind.BOX_SET, BaseItemKind.SERIES, BaseItemKind.SEASON), isMissing = false)
            }
            runCatching { browse.random(q) }.getOrNull()?.let(onPlay)
        }
    }

    fun toggleFavorite() {
        val item = _state.value.item ?: return
        val on = item.userData?.isFavorite != true
        patch(item) { it.copy(isFavorite = on) }
        viewModelScope.launch {
            if (runCatching { browse.setFavorite(item.id, on) }.isFailure) patch(item) { it.copy(isFavorite = !on) }
            else _state.value.item?.let { session.marks.saved(it, ItemMarks.Kind.Favorite) }
        }
    }

    fun togglePlayed() {
        val item = _state.value.item ?: return
        val on = item.userData?.played != true
        // Jellyfin dates the mark (the "Watched 22 Nov" chip); unwatching a whole show makes every episode unwatched again.
        val unplayed = if (on) 0 else if (item.type == BaseItemKind.SERIES || item.type == BaseItemKind.SEASON) item.recursiveItemCount else item.userData?.unplayedItemCount
        patch(item) {
            it.copy(played = on, playbackPositionTicks = 0, playedPercentage = 0.0, lastPlayedDate = if (on) LocalDateTime.now() else null, unplayedItemCount = unplayed)
        }
        viewModelScope.launch {
            if (runCatching { browse.setPlayed(item.id, on) }.isFailure) {
                patch(item) { item.userData ?: it.copy(played = !on) }
                return@launch
            }
            _state.value.item?.let { session.marks.saved(it, ItemMarks.Kind.Played) }
            if (item.type == BaseItemKind.SERIES) refreshSeries()
        }
    }

    /** Marks the open season watched (or unwatched when it already is). */
    fun toggleSeasonPlayed() {
        val season = _state.value.selectedSeason ?: return
        val eps = _state.value.shownEpisodes.orEmpty().filter { !it.isVirtual }
        val on = !(eps.isNotEmpty() && eps.all { it.userData?.played == true })
        viewModelScope.launch {
            if (runCatching { browse.setPlayed(season.id, on) }.isSuccess) refreshSeries()
        }
    }

    /**
     * After a watched mark: the show's counts, its seasons' checks, what Play starts and the open season's episodes, asked
     * together and shown together. With two marks set quickly, only the last one's answers count.
     */
    private suspend fun refreshSeries() {
        val item = _state.value.item ?: return
        val turn = ++refreshes
        val season = _state.value.selected
        coroutineScope {
            val target = async { browse.seriesTarget(item.id) }
            val fresh = async { runCatching { browse.item(item.id) }.getOrNull() }
            val seasons = async { runCatching { browse.seasons(item.id) }.getOrNull() }
            val episodes = async { season?.let { runCatching { browse.episodes(item.id, it) }.getOrNull() } }
            val place = target.await()
            val now = fresh.await()
            val list = seasons.await()
            val eps = episodes.await()
            if (turn == refreshes) _state.update { s ->
                // Another season picked meanwhile brings its own episodes.
                val same = eps != null && s.selected == season
                s.copy(
                    target = place, item = now ?: s.item,
                    seasons = list?.let { l -> l.filter { (it.indexNumber ?: 1) != 0 } + l.filter { it.indexNumber == 0 } } ?: s.seasons,
                    episodes = if (same) eps else s.episodes, episodesFor = if (same) season else s.episodesFor,
                )
            }
        }
        if (turn == refreshes) loadNextToAir()
    }

    private var refreshes = 0

    private fun patch(item: BaseItemDto, change: (UserItemDataDto) -> UserItemDataDto) {
        val data = item.userData ?: blankUserData(item)
        _state.update { s -> s.copy(item = s.item?.copy(userData = change(s.item.userData ?: data))) }
    }

    /** Seasons just requested show as requested straight away. */
    fun markRequested(result: SeasonsResult) {
        _state.update { s -> s.copy(seerr = s.seerr?.let { RequestSeasonsViewModel.markRequested(it, result.seasons, result.is4k, result.status) }) }
    }

    /** The Trailer button: a trailer on the server plays; else Jellyfin's or Seedy's YouTube trailer opens. */
    fun trailer(onTrailer: (Trailer) -> Unit) {
        val item = _state.value.item ?: return
        viewModelScope.launch {
            if ((item.localTrailerCount ?: 0) > 0) {
                runCatching { browse.localTrailers(item.id) }.getOrNull()?.firstOrNull()?.let { return@launch onTrailer(Trailer.Local(it)) }
            }
            item.remoteTrailers?.firstNotNullOfOrNull { it.url?.takeIf(String::isNotBlank) }?.let { return@launch onTrailer(Trailer.Url(it)) }
            val seedy = browse.seedyTrailer(item.id) ?: return@launch
            when {
                seedy.source == "local" && seedy.itemId != null -> uuidOf(seedy.itemId)?.let { id -> runCatching { browse.item(id) }.getOrNull() }?.let { onTrailer(Trailer.Local(it)) }
                seedy.key != null -> onTrailer(Trailer.Url("https://www.youtube.com/watch?v=${seedy.key}"))
            }
        }
    }

    /** The target for the request sheet, from this series. */
    fun seasonsTarget(posterUrl: String?, backdropUrl: String?): SeasonsTarget? {
        val s = _state.value
        val item = s.item ?: return null
        if (s.tmdbId <= 0) return null
        return SeasonsTarget(
            tmdbId = s.tmdbId, title = item.name.orEmpty(), posterUrl = posterUrl, backdropUrl = backdropUrl,
            posterPath = s.seerr?.posterPath, backdropPath = s.seerr?.backdropPath, fromLibrary = true, onServer = s.onServer,
            meta = io.github.arkmind.seedy.core.format.join(item.yearRange, s.gaps.total.takeIf { it > 0 }?.let { tn(it, "{n} season", "{n} seasons") }, item.studios?.firstOrNull()?.name),
        )
    }

    companion object {
        /**
         * How long a page back on screen waits before it asks again (ms). The player reports where it stopped as it closes,
         * once its page has moved away: asked sooner, the server would still tell the old place.
         */
        private const val PlayerCloses = 600L

        /** How long the seasons wait for what Play starts, when that takes longer (ms). */
        private const val PlaceWait = 400L

        /** The web's useMissingSeasons: seasons Seerr knows that aren't on the server and aren't blocked. */
        fun gapsFor(seasons: List<BaseItemDto>, seerr: SeerrDetails?): Gaps {
            if (seerr == null) return Gaps()
            val today = LocalDate.now()
            val onServer = seasons.filter { !it.isVirtual && (it.indexNumber ?: 0) > 0 }.mapNotNull { it.indexNumber }.toSet()
            val known = seerr.seasons.orEmpty().filter { it.seasonNumber > 0 }
            val away = known.filter { it.seasonNumber !in onServer && it.status !in setOf("available", "partial", "blocklisted") }
            fun unaired(day: LocalDate?) = day == null || day.isAfter(today)
            val missing = away.map { s ->
                val day = parseDay(s.airDate)
                MissingSeason(s.seasonNumber, s.name.ifBlank { t("Season {n}", "n" to s.seasonNumber) }, if (unaired(day)) day?.year else null, s.status == "pending" || s.status == "processing")
            }
            val open = missing.filter { !it.requested }
            val requested = missing.filter { it.requested }
            val soon = away.filter { it.status != "pending" && it.status != "processing" && unaired(parseDay(it.airDate)) }
            val nums = open.map { it.n }
            val title = when {
                open.isEmpty() -> ""
                open.size == 1 -> t("{season} is missing", "season" to seasonList(nums))
                open.size <= 4 -> t("{seasons} are missing", "seasons" to seasonList(nums))
                else -> t("{n} seasons are missing", "n" to open.size)
            }
            val line = when {
                open.isEmpty() -> ""
                open.size == 1 -> t("{season} isn't on the server", "season" to seasonList(nums))
                open.size <= 4 -> t("{seasons} aren't on the server", "seasons" to seasonList(nums))
                else -> t("{n} seasons aren't on the server", "n" to open.size)
            }
            val soonDay = soon.singleOrNull()?.let { parseDay(it.airDate) }
            val sub = when {
                soon.size == 1 && soonDay != null -> t("{season} is announced for {year}", "season" to seasonList(listOf(soon[0].seasonNumber)), "year" to soonDay.year)
                soon.isNotEmpty() -> tn(soon.size, "{season} is announced", "{season} are announced", "season" to seasonList(soon.map { it.seasonNumber }))
                requested.isNotEmpty() -> tn(requested.size, "{season} is already requested", "{season} are already requested", "season" to seasonList(requested.map { it.n }))
                else -> ""
            }
            return Gaps(missing, nums, title, line, sub, known.size)
        }
    }
}
