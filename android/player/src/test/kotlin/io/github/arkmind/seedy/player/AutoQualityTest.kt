package io.github.arkmind.seedy.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoQualityTest {
    private val most = Quality.Auto.bitrate

    /** A connection and a player, 200 ms at a time. */
    private inner class Rig(val auto: AutoQuality = AutoQuality()) {
        var now = 1_000L

        /** [ms] at [mbps] with the picture [waiting]; what Auto first asks for on the way. */
        fun run(ms: Long, mbps: Double, waiting: Boolean, need: Long, most: Int = this@AutoQualityTest.most, canRaise: Boolean = true, file: Long? = null): Int? {
            repeat((ms / 200).toInt()) {
                now += 200
                auto.received(now, 200, (mbps * 1_000_000 / 8 / 5).toLong())
                auto.next(now, waiting, need, most, canRaise, file = file)?.let { return it }
            }
            return null
        }

        /** Plays [ms] with [ahead] ms loaded at first, which goes down or up with the connection. */
        fun play(ms: Long, mbps: Double, ahead: Long, need: Long): Int? {
            var left = ahead.toDouble()
            repeat((ms / 200).toInt()) {
                now += 200
                auto.received(now, 200, (mbps * 1_000_000 / 8 / 5).toLong())
                left += 200 * (mbps * 1_000_000 / need - 1)
                auto.next(now, false, need, most, aheadMs = left.toLong())?.let { return it }
            }
            return null
        }
    }

    @Test
    fun runningDryOnASlowerConnectionComesDownToWhatItCarries() {
        val r = Rig()
        // The Minoterie TV: a 12.4 Mbps conversion over 7.5 Mbps.
        assertNull(r.run(4_000, 7.5, waiting = false, need = 12_400_000))
        assertEquals(6_000_000, r.run(1_000, 7.5, waiting = true, need = 12_400_000))
        r.auto.changed(6_000_000, r.now)
        assertEquals(6_000_000, r.auto.cap)
        // It fits now: nothing more to do.
        assertNull(r.run(110_000, 7.5, waiting = false, need = 6_000_000))
    }

    @Test
    fun aGoodConnectionIsLeftAloneWhenThePictureHiccups() {
        val r = Rig()
        r.run(20_000, 80.0, waiting = false, need = 25_000_000)
        assertNull(r.run(10_000, 80.0, waiting = true, need = 25_000_000))
    }

    @Test
    fun openingWaitsAWhileBeforeComingDown() {
        val r = Rig()
        assertNull(r.run(4_800, 1.0, waiting = true, need = 12_000_000))
        assertEquals(1_000_000, r.run(1_000, 1.5, waiting = true, need = 12_000_000))
    }

    @Test
    fun aDroppedConnectionIsNotASlowOne() {
        val r = Rig()
        r.run(20_000, 40.0, waiting = false, need = 20_000_000)
        assertNull(r.run(20_000, 0.0, waiting = true, need = 20_000_000))
        // Back at full speed: the time without anything doesn't count against it.
        assertNull(r.run(8_000, 40.0, waiting = true, need = 20_000_000))
    }

    @Test
    fun runningDryOverAndOverComesDownAStepEvenIfItShouldFit() {
        val r = Rig()
        r.run(10_000, 30.0, waiting = false, need = 20_000_000)
        repeat(2) {
            assertNull(r.run(2_000, 30.0, waiting = true, need = 20_000_000))
            assertNull(r.run(10_000, 30.0, waiting = false, need = 20_000_000))
        }
        assertEquals(15_000_000, r.run(2_000, 30.0, waiting = true, need = 20_000_000))
    }

    @Test
    fun aBetterConnectionBringsTheQualityBackAfterAWhile() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        assertNull(r.run(AutoQuality.RaiseAfterMs - 2_000, 50.0, waiting = false, need = 6_000_000))
        assertEquals(40_000_000, r.run(4_000, 50.0, waiting = false, need = 6_000_000))
    }

    @Test
    fun aLittleBetterGoesUpAStep() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        // 8 Mbps with some to spare, no less.
        assertNull(r.run(600_000, 9.4, waiting = false, need = 6_000_000))
        assertEquals(8_000_000, r.run(60_000, 9.9, waiting = false, need = 6_000_000))
    }

    @Test
    fun theOriginalComesBackOnceItsOwnRateFits() {
        // The Minoterie TV: a 13.4 Mbps file, which only a 15 Mbps limit lets through.
        val file = 13_400_000L
        val r = Rig(AutoQuality().apply { start(10_000_000, 1_000) })
        assertNull(r.run(600_000, 15.5, waiting = false, need = 10_000_000, file = file))
        assertEquals(15_000_000, r.run(60_000, 16.5, waiting = false, need = 10_000_000, file = file))
        // The same file when the server converts it whatever the limit: 15 Mbps of it is 15 Mbps.
        val converted = Rig(AutoQuality().apply { start(10_000_000, 1_000) })
        assertNull(converted.run(600_000, 17.5, waiting = false, need = 10_000_000))
    }

    @Test
    fun theOriginalIsAskedForWithTheLowestLimitThatLetsItThrough() {
        val r = Rig(AutoQuality().apply { start(1_000_000, 1_000) })
        assertEquals(15_000_000, r.run(130_000, 200.0, waiting = false, need = 1_000_000, file = 13_400_000))
        // Above the highest step, or what the settings allow.
        val big = Rig(AutoQuality().apply { start(20_000_000, 1_000) })
        assertEquals(most, big.run(130_000, 200.0, waiting = false, need = 20_000_000, file = 95_000_000))
        val limited = Rig(AutoQuality().apply { start(4_000_000, 1_000) })
        assertEquals(12_000_000, limited.run(130_000, 200.0, waiting = false, need = 4_000_000, most = 12_000_000, file = 13_400_000))
    }

    @Test
    fun aFileThatDidNotComeAsItIsGoesOnUpAsAConversion() {
        val r = Rig(AutoQuality().apply { start(15_000_000, 1_000) })
        assertEquals(40_000_000, r.run(130_000, 50.0, waiting = false, need = 15_000_000, file = 13_400_000))
    }

    @Test
    fun playedFasterItTakesMore() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        assertNull(r.run(600_000, 18.0, waiting = false, need = 12_000_000))
        assertEquals(8_000_000, r.run(60_000, 20.0, waiting = false, need = 12_000_000))
    }

    @Test
    fun aStreamThatTakesLessThanItMayIsAlreadyAtItsBest() {
        val r = Rig(AutoQuality().apply { start(10_000_000, 1_000) })
        assertNull(r.run(600_000, 90.0, waiting = false, need = 4_000_000))
    }

    @Test
    fun aFilePlayingAsItIsIsNeverInterruptedForMore() {
        val r = Rig(AutoQuality().apply { start(10_000_000, 1_000) })
        assertNull(r.run(600_000, 90.0, waiting = false, need = 9_500_000, canRaise = false))
        // The same rate converted: the original is worth it.
        assertEquals(60_000_000, r.run(1_000, 90.0, waiting = false, need = 9_500_000))
    }

    @Test
    fun goingUpTooFarWaitsLongerNextTime() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        r.auto.changed(r.run(130_000, 50.0, waiting = false, need = 6_000_000)!!, r.now)
        r.run(30_000, 7.5, waiting = false, need = 20_000_000)
        assertEquals(6_000_000, r.run(1_000, 7.5, waiting = true, need = 20_000_000))
        r.auto.changed(6_000_000, r.now)
        assertNull(r.run(2 * AutoQuality.RaiseAfterMs - 2_000, 50.0, waiting = false, need = 6_000_000))
        // Not as far as what didn't work.
        assertEquals(20_000_000, r.run(4_000, 50.0, waiting = false, need = 6_000_000))
    }

    @Test
    fun aRaiseThatWorkedEndsTheLongerWait() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        fun up() = r.auto.changed(r.run(2 * AutoQuality.RaiseAfterMs + 2_000, 30.0, waiting = false, need = 6_000_000)!!, r.now)
        fun down() {
            r.run(30_000, 7.5, waiting = false, need = 20_000_000)
            r.auto.changed(r.run(1_000, 7.5, waiting = true, need = 20_000_000)!!, r.now)
        }
        up()
        down()
        up()
        // This one holds; when the connection drops much later, it waits no longer than the first time.
        r.run(AutoQuality.RaiseFailedMs, 30.0, waiting = false, need = 20_000_000, canRaise = false)
        down()
        assertTrue(r.run(AutoQuality.RaiseAfterMs + 2_000, 30.0, waiting = false, need = 6_000_000) != null)
    }

    @Test
    fun whatWasTooMuchComesBackOnceTheConnectionIsBetterStill() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        r.auto.changed(r.run(130_000, 50.0, waiting = false, need = 6_000_000)!!, r.now)
        r.run(30_000, 7.5, waiting = false, need = 20_000_000)
        r.auto.changed(r.run(1_000, 7.5, waiting = true, need = 20_000_000)!!, r.now)
        assertEquals(60_000_000, r.run(300_000, 80.0, waiting = false, need = 6_000_000))
    }

    @Test
    fun aRaiseThatWasTooMuchGoesStraightBackToWhatWorked() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        // The Minoterie TV: 12.5 Mbps for a while, 9 most of the time.
        val to = r.run(130_000, 12.5, waiting = false, need = 6_000_000)
        assertEquals(10_000_000, to)
        r.auto.changed(to!!, r.now)
        r.run(4_000, 9.0, waiting = false, need = 10_000_000)
        assertEquals(6_000_000, r.run(1_000, 9.0, waiting = true, need = 10_000_000))
        r.auto.changed(6_000_000, r.now)
        // Not that far again: 12.5 Mbps isn't better than what misled it. The step before it may do.
        val less = r.run(1_200_000, 12.5, waiting = false, need = 6_000_000)
        assertEquals(8_000_000, less)
        r.auto.changed(less!!, r.now)
        assertNull(r.run(1_200_000, 12.5, waiting = false, need = 8_000_000))
    }

    @Test
    fun aPauseStartsTheWaitOver() {
        val r = Rig(AutoQuality().apply { start(6_000_000, 1_000) })
        assertNull(r.run(110_000, 9.0, waiting = false, need = 6_000_000))
        r.now += 900_000
        // The first seconds after a pause come in fast, which says little.
        assertNull(r.run(20_000, 40.0, waiting = false, need = 6_000_000))
        assertNull(r.run(300_000, 9.0, waiting = false, need = 6_000_000))
    }

    @Test
    fun itComesDownBeforeItRunsDry() {
        val r = Rig()
        // 40 s ahead: time enough, the connection may pick up.
        assertNull(r.play(60_000, 8.0, ahead = 40_000, need = 12_000_000))
        val to = r.play(30_000, 8.0, ahead = 20_000, need = 12_000_000)
        assertEquals(6_000_000, to)
    }

    @Test
    fun aSuddenDropCountsAsItIsNow() {
        val r = Rig()
        assertNull(r.play(30_000, 14.0, ahead = 5_000, need = 12_000_000))
        // The last seconds, not the good half minute before them.
        assertEquals(4_000_000, r.play(20_000, 5.5, ahead = 12_000, need = 12_000_000)?.also { assertTrue(r.now < 45_000) })
    }

    @Test
    fun littleLoadedAheadIsFineWhileItGrows() {
        val r = Rig()
        assertNull(r.play(60_000, 14.0, ahead = 1_000, need = 12_000_000))
    }

    @Test
    fun neverAboveWhatTheSettingsAllow() {
        val r = Rig(AutoQuality().apply { start(4_000_000, 1_000) })
        assertEquals(8_000_000, r.run(130_000, 90.0, waiting = false, need = 4_000_000, most = 8_000_000))
        r.auto.changed(8_000_000, r.now)
        assertNull(r.run(600_000, 90.0, waiting = false, need = 8_000_000, most = 8_000_000))
    }

    @Test
    fun aRefusalGoesBackAndAsksAgainLater() {
        val r = Rig()
        r.run(4_000, 7.5, waiting = false, need = 12_400_000)
        val to = r.run(1_000, 7.5, waiting = true, need = 12_400_000)!!
        r.auto.changed(to, r.now)
        r.auto.refused(null, r.now)
        assertNull(r.auto.cap)
        assertNull(r.run(AutoQuality.RetryMs - 1_000, 7.5, waiting = true, need = 12_400_000))
        assertEquals(6_000_000, r.run(2_000, 7.5, waiting = true, need = 12_400_000))
    }

    @Test
    fun theSpeedNeedsEnoughToTellAndForgets() {
        val link = LinkSpeed()
        link.add(1_000, 200, 200_000)
        assertNull(link.bps(1_000))
        // A fast connection says so with a few short downloads.
        link.add(2_000, 200, 4_800_000)
        assertEquals(100_000_000L, link.bps(2_000))
        assertFalse(link.silent)
        link.add(3_000, 3_000, 0)
        assertTrue(link.silent)
        assertNull(link.bps(2_000 + LinkSpeed.StaleMs + 1))
    }

    @Test
    fun whatAConnectionCarriesIsKnownForAWhile() {
        AutoQuality.remember("server 1", 6_000_000, 0)
        assertEquals(6_000_000, AutoQuality.known("server 1", 1_000))
        assertNull(AutoQuality.known("server 2", 1_000))
        assertNull(AutoQuality.known("server 1", AutoQuality.KnownMs))
        assertNull(AutoQuality.known(null, 0))
        AutoQuality.remember("server 1", null, 2_000)
        assertNull(AutoQuality.known("server 1", 2_000))
    }
}
