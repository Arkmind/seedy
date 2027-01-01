package io.github.arkmind.seedy.core.feature

import io.github.arkmind.seedy.core.browse.Browse
import io.github.arkmind.seedy.core.format.inProgress
import io.github.arkmind.seedy.core.format.watchedChip
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

/** Watching a title again: Jellyfin keeps it played and saves the new position next to it. */
class RewatchTest {
    private val runtime = 7_200L * 10_000_000

    private fun item(type: BaseItemKind, played: Boolean, position: Long = 0, percent: Double? = null): BaseItemDto {
        val id = UUID.nameUUIDFromBytes("$type".toByteArray())
        val data = UserItemDataDto(
            playbackPositionTicks = position, playCount = 1, isFavorite = false, played = played, key = "", itemId = id,
            playedPercentage = percent ?: if (position > 0) position * 100.0 / runtime else null, lastPlayedDate = LocalDateTime.of(2027, 1, 1, 22, 0),
        )
        return BaseItemDto(id = id, type = type, runTimeTicks = runtime, userData = data)
    }

    private fun again(item: BaseItemDto, target: Browse.Target? = null) = DetailsViewModel.State(item = item, target = target).again

    @Test
    fun aMovie() {
        val seen = item(BaseItemKind.MOVIE, played = true)
        val rewatching = item(BaseItemKind.MOVIE, played = true, position = runtime / 10)
        assertTrue(again(seen))
        assertFalse(seen.inProgress)
        assertFalse(again(rewatching))
        assertTrue(rewatching.inProgress)
        assertTrue(item(BaseItemKind.MOVIE, played = false, position = runtime / 10).inProgress)
    }

    @Test
    fun aShow() {
        val show = item(BaseItemKind.SERIES, played = true, percent = 100.0)
        val episode = item(BaseItemKind.EPISODE, played = true)
        assertFalse(show.inProgress)
        assertTrue(again(show, Browse.Target(episode, resume = false, first = true)))
        // An episode started again, then the one after it.
        assertFalse(again(show, Browse.Target(item(BaseItemKind.EPISODE, played = true, position = runtime / 2), resume = true)))
        assertFalse(again(show, Browse.Target(episode, resume = false)))
    }

    @Test
    fun theChipsDateIsNotTheRewatchs() {
        val today = LocalDate.of(2027, 1, 2)
        assertEquals("Watched 1 Jan", watchedChip(item(BaseItemKind.MOVIE, played = true), today))
        assertEquals("Watched", watchedChip(item(BaseItemKind.MOVIE, played = true, position = runtime / 10), today))
    }
}
