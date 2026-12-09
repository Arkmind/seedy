package io.github.arkmind.seedy.core.offline

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class SmartRulesTest {
    private val a = (1..4).map { episode(showA, 1, it) }
    private val b = (1..4).map { episode(showB, 2, it) }

    @Test
    fun nextEpisodesComeFirstThenNewThenTheFollowingOnesInTurns() {
        val fresh = b[1]
        val list = movie(10)
        val pick = movie(20)
        val c = SmartRules.candidates(listOf(SmartRules.Show(showA.toString(), a), SmartRules.Show(showB.toString(), b)), ahead = 3, new = listOf(fresh), watchlist = listOf(list), picks = listOf(pick))
        assertEquals(listOf(a[0], b[0], fresh, a[1], a[2], b[2], list, pick).map { it.id }, c.map { it.item.id })
        assertEquals(listOf("next", "next", "new", "next", "next", "next", "watchlist", "picks"), c.map { it.reason })
    }

    @Test
    fun aNewEpisodeCountsOnlyWhenItsShowIsUpToIt() {
        // Someone on season 2 of show B, and a whole later season just arrived.
        val later = (1..6).map { episode(showB, 4, it) }
        val c = SmartRules.candidates(listOf(SmartRules.Show(showB.toString(), b)), ahead = 2, new = later + b[1])
        assertEquals(listOf(b[0], b[1]).map { it.id }, c.map { it.item.id })
        assertEquals(listOf("next", "new"), c.map { it.reason })
    }

    @Test
    fun withNextEpisodesOffOnlyTheNewOnesAShowIsUpToCount() {
        val c = SmartRules.candidates(listOf(SmartRules.Show(showB.toString(), b)), ahead = 2, new = listOf(b[0], episode(showB, 4, 1)), next = false)
        assertEquals(listOf(b[0].id), c.map { it.item.id })
        assertEquals(listOf("new"), c.map { it.reason })
    }

    @Test
    fun watchedTitlesAndRepeatsAreLeftOut() {
        val watched = a[0].copy(userData = a[0].userData?.copy(played = true))
        val c = SmartRules.candidates(listOf(SmartRules.Show(showA.toString(), listOf(watched) + a.drop(1))), ahead = 1, new = listOf(a[1]), watchlist = listOf(movie(1, played = true)))
        assertEquals(listOf(a[1].id), c.map { it.item.id })
    }

    @Test
    fun onlyTheMostRecentlyWatchedShowsCount() {
        val shows = (1..SmartRules.MAX_SHOWS + 2).map { n -> SmartRules.Show("show$n", listOf(episode(UUID(10L + n, 0), 1, 1))) }
        val c = SmartRules.candidates(shows, ahead = 2)
        assertEquals(shows.take(SmartRules.MAX_SHOWS).map { it.episodes[0].id }, c.map { it.item.id })
    }

    @Test
    fun theSpaceDecidesAndHandSavedTitlesStayOutsideIt() {
        val c = SmartRules.candidates(listOf(SmartRules.Show(showA.toString(), a)), ahead = 4)
        // a[0] saved by hand (doesn't count), a[1] already a smart pick (kept), a later smart pick that fell out goes.
        val entries = listOf(entry(a[0]), entry(a[1], smart = true), entry(movie(9), smart = true))
        val plan = SmartRules.plan(c, entries, budget = 2_500_000_000) { 1_000_000_000 }
        assertEquals(listOf(a[2].id), plan.add.map { it.item.id })
        assertEquals(setOf(a[1].id.toString(), a[2].id.toString()), plan.keep)
        assertEquals(listOf(movie(9).id.toString()), plan.remove)
    }

    @Test
    fun aTitleTooBigForWhatsLeftLetsASmallerOneIn() {
        val big = movie(1)
        val small = movie(2)
        val plan = SmartRules.plan(listOf(SmartRules.Candidate(big, "watchlist"), SmartRules.Candidate(small, "watchlist")), emptyList(), budget = 3_000_000_000) {
            if (it.id == big.id) 5_000_000_000 else 2_000_000_000
        }
        assertEquals(listOf(small.id), plan.add.map { it.item.id })
    }
}
