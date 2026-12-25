package io.github.arkmind.seedy.tv

import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.lifecycle.ViewModelStore
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.i18n.Lang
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

/** Changing the language starts the screens over, but Home's rows outlive that: they follow it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeLanguageTest {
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
        I18n.load(context, Lang.En)
    }

    @Test
    fun rowsOnScreenAreRenamedAndAskedForAgain() {
        val home = home()
        settle { home.state.value.rows.run { isNotEmpty() && none { it.loading } } }
        assertEquals(listOf("Continue watching", "Next up", "My media"), home.titles())
        server.languages.clear()

        I18n.load(context, Lang.Fr)
        // At once: no waiting for the server.
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("Reprendre la lecture", "À suivre", "Mes médias"), home.titles())
        settle { "fr" in server.languages }
        assertEquals(setOf("fr"), server.languages.toSet())
    }

    /** A profile in another language opens: its Home has only started loading when the language changes. */
    @Test
    fun rowsStillOnTheirWayComeInTheNewLanguage() {
        val home = home()
        I18n.load(context, Lang.Fr)
        settle { home.state.value.rows.run { isNotEmpty() && none { it.loading } } }
        assertEquals(listOf("Reprendre la lecture", "À suivre", "Mes médias"), home.titles())
    }

    private fun home(): HomeViewModel {
        val account = SavedAccount(Alex, "Alex", "device", token = Alex)
        val saved = SavedServer("home", "Home", "http://127.0.0.1:${server.port}", accounts = listOf(account), lastUserId = Alex)
        val session = runBlocking {
            val core = SeedyCore(context, "1.0.0")
            core.store.update { it.copy(servers = listOf(saved), currentServerId = saved.id) }
            core.sessions.background(saved, account)!!
        }
        return HomeViewModel(session).also { kept.put("home", it) }
    }

    private fun HomeViewModel.titles() = state.value.rows.map { it.title }

    /** Lets the app's work run (the main thread's here, the rest on its own) until [done]. */
    private fun settle(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private companion object {
        const val Alex = "11111111-1111-1111-1111-111111111111"
    }
}
