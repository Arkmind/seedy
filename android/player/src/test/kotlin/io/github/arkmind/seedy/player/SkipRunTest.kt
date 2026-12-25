package io.github.arkmind.seedy.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipRunTest {
    private val hour = 3_600_000L

    @Test
    fun oneSkipPlaysAtOnce() {
        val run = SkipRun()
        assertEquals(SkipRun.Skip(130_000, now = true), run.add(from = 100_000, by = 30_000, last = hour))
        assertNull(run.waiting)
        assertNull(run.end())
    }

    @Test
    fun theOnesAfterItAddUpAndPlayInOneGo() {
        val run = SkipRun()
        assertTrue(run.add(100_000, 30_000, hour).now)
        // The video isn't there yet, or already a little further: the run goes on from where it leads.
        assertEquals(SkipRun.Skip(160_000, now = false), run.add(100_000, 30_000, hour))
        assertEquals(SkipRun.Skip(190_000, now = false), run.add(131_000, 30_000, hour))
        assertEquals(190_000L, run.waiting)
        assertEquals(190_000L, run.end())
        // The next one starts a new run, from where the video is.
        assertEquals(SkipRun.Skip(181_000, now = true), run.add(191_000, -10_000, hour))
    }

    @Test
    fun thereAndBackLeavesNothingToPlay() {
        val run = SkipRun()
        run.add(100_000, 30_000, hour)
        run.add(100_000, 30_000, hour)
        run.add(100_000, -30_000, hour)
        assertNull(run.waiting)
        assertNull(run.end())
    }

    @Test
    fun itStaysInsideTheVideo() {
        val run = SkipRun()
        assertEquals(0L, run.add(5_000, -10_000, hour).toMs)
        run.end()
        assertEquals(hour, run.add(hour - 5_000, 30_000, hour).toMs)
        assertFalse(run.add(hour, 30_000, hour).now)
        assertNull(run.waiting)
        run.end()
        assertEquals(0L, run.add(5_000, 30_000, -250).toMs)
    }

    @Test
    fun itLandsNearNotSomewhereElse() {
        assertEquals(2_000L, SkipRun.slackMs(30_000))
        assertEquals(2_000L, SkipRun.slackMs(-10_000))
        assertEquals(1_250L, SkipRun.slackMs(5_000))
    }
}
