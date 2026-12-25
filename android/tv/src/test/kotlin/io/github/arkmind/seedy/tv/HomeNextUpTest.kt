package io.github.arkmind.seedy.tv

import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.lifecycle.ViewModelStore
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.feature.HomeViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings · Home screen › Show Next up in Continue watching, for someone who also hid Next up's own row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeNextUpTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val server = FakeJellyfin(Alex)
    private val kept = ViewModelStore()

    @Before
    fun open() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "tv")
    }

    @After
    fun close() {
        kept.clear()
        server.close()
    }

    @Test
    fun nextEpisodesAreInContinueWatching() =
        assertEquals(mapOf("Continue watching" to listOf("In progress", "Next episode")), rows(combine = true))

    @Test
    fun hiddenWithoutTheSwitchItStaysHidden() =
        assertEquals(mapOf("Continue watching" to listOf("In progress")), rows(combine = false))

    /** Home's rows, each with its titles, once they're in. */
    private fun rows(combine: Boolean): Map<String, List<String?>> {
        val going = title(1, "In progress")
        val next = title(2, "Next episode")
        server.answers = mapOf(
            "/Seedy/Client" to """{"api":1}""",
            "/Seedy/Me" to """{"prefs":{"hiddenRows":["nextup"],"custom":{"home.combineNextUp":$combine}}}""",
            "/Seedy/Home" to """{"rows":[{"id":"continue","kind":"continue"},{"id":"nextup","kind":"nextup"}]}""",
            "/Seedy/Home/Continue" to list(going),
            "/Seedy/Home/NextUp" to list(next),
            "/Seedy/Home/Watching" to list(going, next),
            "/UserViews" to list(),
        )
        val account = SavedAccount(Alex, "Alex", "device", token = Alex)
        val saved = SavedServer("home", "Home", "http://127.0.0.1:${server.port}", accounts = listOf(account), lastUserId = Alex)
        val session = runBlocking {
            val core = SeedyCore(context, "1.0.0")
            core.store.update { it.copy(servers = listOf(saved), currentServerId = saved.id) }
            core.sessions.background(saved, account)!!
        }
        val home = HomeViewModel(session).also { kept.put("home", it) }
        val end = System.nanoTime() + 5_000_000_000
        while (home.state.value.rows.run { isEmpty() || any { it.loading } } && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        return home.state.value.rows.associate { r -> r.title to r.items.orEmpty().map { it.name } }
    }

    private fun title(n: Int, name: String) = """{"Id":"0000000000000000000000000000000$n","Name":"$name","Type":"Episode","MediaType":"Video"}"""

    private fun list(vararg titles: String) = """{"Items":[${titles.joinToString(",")}],"TotalRecordCount":${titles.size},"StartIndex":0}"""

    private companion object {
        const val Alex = "11111111-1111-1111-1111-111111111111"
    }
}
