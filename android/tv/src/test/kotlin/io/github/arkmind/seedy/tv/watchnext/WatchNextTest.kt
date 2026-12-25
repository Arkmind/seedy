package io.github.arkmind.seedy.tv.watchnext

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.work.Configuration
import androidx.work.WorkManager
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.data.SavedAccount
import io.github.arkmind.seedy.core.data.SavedServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** The TV home screen's row holds one profile's cards: the last one signed in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchNextTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val programs = Programs()
    private val server = Server()

    @Before
    fun open() {
        ShadowContentResolver.registerProviderInternal(TvContract.AUTHORITY, programs)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "tv")
    }

    @After
    fun close() = server.close()

    @Test
    fun theOtherProfilesCardsGoBeforeTheNewOnesCome() = runBlocking {
        programs.add("home:$Alex:1", "home:$Alex:2")
        val seen = mutableListOf<List<String>>()
        WatchNext.show(context.contentResolver, listOf("home:$Sam:1", "home:$Sam:2").map { key ->
            card(key) { seen += programs.keys() }
        })
        assertEquals(listOf(emptyList(), listOf("home:$Sam:1")), seen)
        assertEquals(listOf("home:$Sam:1", "home:$Sam:2"), programs.keys())
    }

    @Test
    fun aCardThatFailsLeavesNoneOfTheOtherProfiles() = runBlocking {
        programs.add("home:$Alex:1")
        val shown = runCatching {
            WatchNext.show(context.contentResolver, listOf(card("home:$Sam:1"), card("home:$Sam:2") { error("no picture") }))
        }
        assertTrue(shown.isFailure)
        assertEquals(listOf("home:$Sam:1"), programs.keys())
    }

    @Test
    fun aCardThePersonRemovedStaysAwayUntilPlayedAgain() = runBlocking {
        programs.add("home:$Sam:1", "home:$Sam:2", browsable = false)
        WatchNext.show(context.contentResolver, listOf(card("home:$Sam:1", engaged = 1), card("home:$Sam:2", engaged = 9)))
        assertEquals(mapOf("home:$Sam:1" to false, "home:$Sam:2" to true), programs.rows.values.associate { it.key to it.browsable })
    }

    @Test
    fun aServerThatDoesntAnswerKeepsOnlyTheLastProfilesCards() = runBlocking {
        programs.add("home:$Alex:1", "home:$Sam:1")
        server.close()
        WatchNext.sync(context, core(last = Sam))
        assertEquals(listOf("home:$Sam:1"), programs.keys())
    }

    @Test
    fun openingAnotherProfileTakesTheLastOnesCardsAway() {
        // The refreshes themselves do nothing here (no SeedyApp): what's left is what the switch does on its own.
        WorkManager.initialize(context, Configuration.Builder().build())
        val core = core(last = Alex)
        programs.add("home:$Alex:1")
        WatchNext.watch(Robolectric.buildActivity(ComponentActivity::class.java).setup().get(), core)
        open(core, Alex)
        settle()
        assertEquals(listOf("home:$Alex:1"), programs.keys())
        // "Who's watching?": still the last profile's.
        runBlocking { core.sessions.switchProfile() }
        settle()
        assertEquals(listOf("home:$Alex:1"), programs.keys())
        open(core, Sam)
        settle { programs.keys().isEmpty() }
        assertEquals(emptyList<String>(), programs.keys())
    }

    private fun core(last: String) = SeedyCore(context, "1.0.0").also { core ->
        val accounts = listOf(Alex, Sam).map { SavedAccount(it, it, "device-$it", token = it) }
        val home = SavedServer("home", "Home", "http://127.0.0.1:${server.port}", accounts = accounts, lastUserId = last)
        runBlocking { core.store.update { it.copy(servers = listOf(home), currentServerId = home.id) } }
    }

    private fun open(core: SeedyCore, user: String) = runBlocking {
        val home = core.store.current().currentServer!!
        assertTrue(core.sessions.resume(home, home.account(user)!!, user))
    }

    /** Lets the app's work run (the main thread's here, the rest on its own) until [done], or for a moment. */
    private fun settle(done: () -> Boolean = { false }) {
        val end = System.nanoTime() + 1_500_000_000
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun card(key: String, engaged: Long = 5, written: () -> Unit = {}) = WatchNext.Card(key, engaged) {
        written()
        ContentValues().apply {
            put(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, key)
            put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, engaged)
        }
    }

    /** Android TV's store of programs, as far as the row goes. */
    private class Programs : ContentProvider() {
        class Row(val key: String, val browsable: Boolean, val engaged: Long)

        val rows = java.util.Collections.synchronizedMap(sortedMapOf<Long, Row>())
        private var last = 0L

        fun keys(): List<String> = synchronized(rows) { rows.values.map { it.key } }

        fun add(vararg keys: String, browsable: Boolean = true) = keys.forEach { rows[++last] = Row(it, browsable, 5) }

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(projection!!).apply {
                synchronized(rows) {
                    rows.forEach { (id, row) ->
                        addRow(projection.map {
                            when (it) {
                                WatchNextPrograms._ID -> id
                                WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID -> row.key
                                WatchNextPrograms.COLUMN_BROWSABLE -> if (row.browsable) 1 else 0
                                WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS -> row.engaged
                                else -> null
                            }
                        })
                    }
                }
            }

        private fun row(values: ContentValues?) = Row(
            values!!.getAsString(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID), true,
            values.getAsLong(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS),
        )

        override fun insert(uri: Uri, values: ContentValues?): Uri = ContentUris.withAppendedId(uri, ++last).also { rows[last] = row(values) }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            rows[ContentUris.parseId(uri)] = row(values)
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (uri == WatchNextPrograms.CONTENT_URI) return rows.size.also { rows.clear() }
            return if (rows.remove(ContentUris.parseId(uri)) != null) 1 else 0
        }
    }

    /** A Jellyfin without Seedy that only knows who is asking: the token is the person's id. */
    private class Server {
        private val socket = ServerSocket(0)
        val port: Int = socket.localPort

        init {
            thread(isDaemon = true) { runCatching { while (true) answer(socket.accept()) } }
        }

        private fun answer(client: Socket) = client.use {
            val head = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile(String::isNotEmpty).toList()
            val user = listOf(Alex, Sam).firstOrNull { id -> head.any { line -> line.startsWith("Authorization", true) && "Token=\"$id\"" in line } }
            val known = user != null && head.first().startsWith("GET /Users/Me ")
            val body = if (known) """{"Name":"$user","Id":"$user","HasPassword":true,"HasConfiguredPassword":true,"HasConfiguredEasyPassword":false,"EnableAutoLogin":false}""" else ""
            val status = if (known) "200 OK" else "404 Not Found"
            it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
        }

        fun close() = socket.close()
    }

    private companion object {
        const val Alex = "11111111-1111-1111-1111-111111111111"
        const val Sam = "22222222-2222-2222-2222-222222222222"
    }
}
