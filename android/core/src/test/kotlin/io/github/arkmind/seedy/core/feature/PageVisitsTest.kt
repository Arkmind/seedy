package io.github.arkmind.seedy.core.feature

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageVisitsTest {
    private var seconds = 0L
    private val visits = PageVisits { seconds * 1_000_000_000L }

    @Test
    fun loadsAgainFromTheSecondTime() {
        assertFalse(visits.loadAgain())
        assertTrue(visits.loadAgain())
    }

    @Test
    fun aPageMadeWellBeforeLoadsAgainTheFirstTime() {
        seconds = 60
        assertTrue(visits.loadAgain())
    }

    @Test
    fun aPageMadeAMomentBeforeDoesNot() {
        seconds = 3
        assertFalse(visits.loadAgain())
    }

    @Test
    fun aPageThatKeepsWhatItHadOnlyLoadsAgainWhenFirstShownLate() {
        seconds = 60
        assertTrue(visits.lateStart())
        seconds = 600
        assertFalse(visits.lateStart())
    }
}
