package io.github.arkmind.seedy.core.offline

import org.jellyfin.sdk.model.api.BaseItemDto

/**
 * Settings · Downloads › Smart Download: which titles to keep on the device, most likely to be played first: every
 * show's next episode (Jellyfin's Next up, most recently watched show first), new episodes of shows being followed,
 * the shows' following episodes (up to "n ahead"), the watchlist's top titles, then picks like what was finished.
 * Titles are taken in that order until Smart Download's space is used. Titles someone saved by hand stay and don't
 * count; smart picks that fall out of the plan (watched, show dropped, less space) go.
 *
 * A show counts as being watched when one of its episodes was played in the last [RECENT_DAYS] days and at least one
 * was watched to the end, and only the [MAX_SHOWS] most recent ones do: a show started months ago and left, one only
 * sampled, or a long Next up list, doesn't fill the device.
 */
object SmartRules {
    /** Days since a show's last played episode for it to count as being watched. */
    const val RECENT_DAYS = 14L

    /** Shows whose next episodes it keeps, the most recently watched first. */
    const val MAX_SHOWS = 4

    /** A show being watched: its coming episodes in order, the next one first. */
    data class Show(val seriesId: String, val episodes: List<BaseItemDto>)

    /** A title Smart Download may keep, and why ("next", "new", "watchlist", "picks"). */
    data class Candidate(val item: BaseItemDto, val reason: String)

    data class Plan(val add: List<Candidate>, val remove: List<String>, val keep: Set<String>)

    /**
     * The candidates in the order they're kept: each show's next episode, then [new] ones, then the shows' following
     * episodes in turns (every show's second, then every show's third…), then [watchlist], then [picks]. A new episode
     * counts only when its show is up to it (among its next [ahead]), not in a later season someone hasn't reached.
     * [next] false (Smart Download's next episodes off): [shows] only say which new episodes count.
     */
    fun candidates(
        shows: List<Show>,
        ahead: Int,
        new: List<BaseItemDto> = emptyList(),
        watchlist: List<BaseItemDto> = emptyList(),
        picks: List<BaseItemDto> = emptyList(),
        next: Boolean = true,
    ): List<Candidate> {
        val queues = shows.take(MAX_SHOWS).map { s -> s.episodes.filter { it.userData?.played != true }.take(ahead.coerceAtLeast(0)) }
        val upcoming = queues.flatten().map { it.id }.toSet()
        return buildList {
            if (next) queues.forEach { q -> q.firstOrNull()?.let { add(Candidate(it, "next")) } }
            new.filter { it.userData?.played != true && it.id in upcoming }.forEach { add(Candidate(it, "new")) }
            if (next) for (round in 1 until ahead) queues.forEach { q -> q.getOrNull(round)?.let { add(Candidate(it, "next")) } }
            watchlist.filter { it.userData?.played != true }.forEach { add(Candidate(it, "watchlist")) }
            picks.filter { it.userData?.played != true }.forEach { add(Candidate(it, "picks")) }
        }.distinctBy { it.item.id }
    }

    /** [budget]: bytes Smart Download may hold; [size]: a title's bytes as it would be saved. */
    fun plan(candidates: List<Candidate>, entries: List<OfflineEntry>, budget: Long, size: (BaseItemDto) -> Long): Plan {
        val have = entries.associateBy { it.itemId }
        var used = 0L
        val keep = mutableSetOf<String>()
        val add = mutableListOf<Candidate>()
        for (c in candidates) {
            val id = c.item.id.toString()
            val e = have[id]
            // Saved by hand: it stays whatever happens, outside Smart Download's space.
            if (e != null && !e.smart) continue
            val bytes = e?.size?.takeIf { it > 0 } ?: size(c.item)
            // Too big for what's left: a later, smaller one may still fit.
            if (used + bytes > budget) continue
            used += bytes
            keep += id
            if (e == null) add += c
        }
        val remove = entries.filter { it.smart && it.itemId !in keep }.map { it.itemId }
        return Plan(add, remove, keep)
    }
}
