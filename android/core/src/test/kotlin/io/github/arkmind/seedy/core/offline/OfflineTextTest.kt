package io.github.arkmind.seedy.core.offline

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineTextTest {
    @Test
    fun sizes() {
        assertEquals("850 MB", OfflineText.size(850_000_000))
        assertEquals("4.2 GB", OfflineText.size(4_200_000_000))
        assertEquals("17 GB", OfflineText.size(17_400_000_000))
        assertEquals("1 MB", OfflineText.size(10_000))
    }

    @Test
    fun names() {
        assertEquals("Show 1 · S1 E3", OfflineText.name(episode(showA, 1, 3)))
        assertEquals("Movie 4", OfflineText.name(movie(4)))
    }

    @Test
    fun whenAWatchedDownloadGoes() {
        val now = 1_000_000_000_000
        assertEquals("goes in 3 days", OfflineText.goesIn(now + 2 * 86_400_000L + 1, now))
        assertEquals("goes in 1 day", OfflineText.goesIn(now + 3_600_000L, now))
        assertEquals("goes today", OfflineText.goesIn(now - 1, now))
    }

    @Test
    fun backOnlineSaysWhatWasSent() {
        val s = OfflineSync.Summary(watched = listOf("The Pass"), places = listOf("The Quiet Engine"), watchlist = 1)
        assertEquals(
            "The Pass marked watched, your place in The Quiet Engine and 1 watchlist change. Downloads picked up again.",
            OfflineText.backOnline(s, downloading = true),
        )
        assertEquals("2 titles marked watched.", OfflineText.backOnline(OfflineSync.Summary(watched = listOf("A", "B")), downloading = false))
        assertEquals("Downloads picked up again.", OfflineText.backOnline(OfflineSync.Summary(), downloading = true))
    }
}
