package io.github.arkmind.seedy.core.offline

import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineLibraryTest {
    private val e1 = episode(showA, 1, 1)
    private val e2 = episode(showA, 1, 2)
    private val e3 = episode(showA, 1, 3)

    @Test
    fun theViewGroupsShowsAndKeepsTheQueueInOrder() {
        val entries = listOf(
            entry(e2, doneAt = 2), entry(e1, doneAt = 1), entry(movie(1), doneAt = 5),
            entry(e3, OfflineState.Queued), entry(movie(2), OfflineState.Downloading), entry(movie(3), OfflineState.Failed),
        )
        val v = OfflineLibrary.view(entries)
        assertEquals(listOf(movie(1).id.toString()), v.movies.map { it.itemId })
        assertEquals(1, v.shows.size)
        assertEquals(listOf(e1.id, e2.id), v.shows[0].episodes.map { it.id })
        assertEquals(listOf(movie(2).id.toString(), e3.id.toString()), v.coming.map { it.itemId })
        assertEquals(1, v.failed.size)
        assertEquals(2, v.titles)
    }

    @Test
    fun nextEpisodeIsTheNextSavedOne() {
        val entries = listOf(entry(e1), entry(e3), entry(e2, OfflineState.Paused))
        assertEquals(e3.id, OfflineLibrary.nextEpisode(entries, e1)?.id)
        assertNull(OfflineLibrary.nextEpisode(entries, e3))
        assertNull(OfflineLibrary.nextEpisode(entries, movie(1)))
    }

    @Test
    fun localProgressWinsWhenItIsNewer() {
        val p = LocalProgress(positionTicks = 9_000_000_000, played = false, at = System.currentTimeMillis())
        val item = OfflineLibrary.withProgress(e1, p)
        assertEquals(9_000_000_000, item.userData?.playbackPositionTicks)
        assertEquals(30.0, item.userData?.playedPercentage ?: 0.0, 0.01)
        val done = OfflineLibrary.withProgress(e1, p.copy(played = true))
        assertTrue(done.userData?.played == true)
        assertEquals(0L, done.userData?.playbackPositionTicks)
    }

    @Test
    fun favoritesChangedOfflineShow() {
        val local = OfflineLibrary.Local(actions = listOf(OfflineAction(e1.id.toString(), "favorite", true, 1, "Episode 1")))
        assertTrue(local.apply(e1).userData?.isFavorite == true)
        assertFalse(local.apply(e2).userData?.isFavorite == true)
    }

    @Test
    fun detailsOfAShowStartOnItsNextSavedEpisode() {
        val watched = e1.copy(userData = e1.userData?.copy(played = true))
        val entries = listOf(entry(watched), entry(e2))
        val state = OfflineLibrary.details(entries, { null }, OfflineLibrary.Local(), e2.id)
        assertEquals(BaseItemKind.SERIES, state?.item?.type)
        assertEquals(e2.id, state?.target?.item?.id)
        assertEquals(listOf(e1.id, e2.id), state?.episodes?.map { it.id })
        assertNull(OfflineLibrary.details(entries, { null }, OfflineLibrary.Local(), movie(1).id))
    }
}
