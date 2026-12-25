package io.github.arkmind.seedy.tv

import io.github.arkmind.seedy.tv.watchnext.WatchNext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the TV home's Continue watching row is refreshed. */
class WatchNextWaitTest {
    private val alex = true to "in:home:alex"
    private val kids = true to "in:home:kids"
    private val picking = true to "out:home"

    @Test
    fun openingSeedyLeavesHomeTheServerFirst() = assertEquals(WatchNext.AfterOpening, WatchNext.wait(null, alex))

    /** Through "Who's watching?": the row must not keep the other profile's titles for a minute. */
    @Test
    fun anotherProfileIsAtOnce() {
        assertEquals(0L, WatchNext.wait(alex, picking))
        assertEquals(0L, WatchNext.wait(picking, kids))
        assertEquals("straight from one to the other", 0L, WatchNext.wait(alex, kids))
    }

    @Test
    fun theSettingTurnedOnIsAtOnce() = assertEquals(0L, WatchNext.wait(false to "in:home:alex", alex))

    /** The new profile has another language: the screens start over, and that refresh must not be put off. */
    @Test
    fun aReloadChangesNothing() = assertNull(WatchNext.wait(kids, kids))
}
