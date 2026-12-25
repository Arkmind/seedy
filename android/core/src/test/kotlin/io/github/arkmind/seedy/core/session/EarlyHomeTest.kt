package io.github.arkmind.seedy.core.session

import io.github.arkmind.seedy.core.seedy.HomeRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyHomeTest {
    private val rows = listOf(HomeRow("continue", "continue"), HomeRow("nextup", "nextup"))
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())

    @Test
    fun givenOutOnce() = runBlocking {
        val home = EarlyHome(scope, {}, { rows }, { emptyList() })
        assertEquals(rows, home.rows())
        assertNull("a reload asks the server again", home.rows())
        assertEquals(emptyList<Any>(), home.libraries())
        assertNull(home.libraries())
    }

    @Test
    fun rowsWaitForTheWords() = runBlocking {
        val words = CompletableDeferred<Unit>()
        var asked = false
        val home = EarlyHome(scope, { words.await() }, { asked = true; rows }, { emptyList() })
        assertFalse(asked)
        words.complete(Unit)
        assertTrue(asked)
        assertEquals(rows, home.rows())
    }

    @Test
    fun nothingWhenTheServerFails() = runBlocking {
        val home = EarlyHome(scope, {}, { error("away") }, { error("away") })
        assertNull(home.rows())
        assertNull(home.libraries())
        // No rows at all: Home falls back to Jellyfin's own, as when it asks by itself.
        assertNull(EarlyHome(scope, {}, { emptyList() }, { emptyList() }).rows())
    }
}
