package io.github.arkmind.seedy

import android.view.KeyEvent
import io.github.arkmind.seedy.core.remote.VolumeKeys
import android.app.UiModeManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.session.SessionState
import io.github.arkmind.seedy.mobile.MobileApp
import io.github.arkmind.seedy.mobile.notify.RequestAlerts
import io.github.arkmind.seedy.mobile.notify.RequestLinks
import io.github.arkmind.seedy.mobile.twostep.SignInNotes
import io.github.arkmind.seedy.tv.TvApp
import io.github.arkmind.seedy.tv.watchnext.WatchNext
import io.github.arkmind.seedy.tv.watchnext.WatchNextLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalCoroutinesApi::class)
/** One activity for phones and TVs: the TV screens on a television, the phone screens everywhere else. */
class MainActivity : ComponentActivity() {
    private var ready = false
    private var tv = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { !ready }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val core = (application as SeedyApp).core
        tv = isTelevision()
        if (tv) WatchNextLinks.take(intent) else takeLinks(intent)

        // The language this device showed last, so the first screen is already in it.
        val words = lifecycleScope.launch(Dispatchers.Default) { I18n.load(this@MainActivity, I18n.resolve(core.store.current().lang)) }
        // The server is asked meanwhile. The session opens once the words are in: what follows it (titles, notifications)
        // is in that language.
        lifecycleScope.launch {
            if (core.sessions.state.value == SessionState.Starting) core.sessions.start(words = { words.join() }, answered = { words.join() })
        }
        lifecycleScope.launch {
            words.join()
            setContent { if (tv) TvApp(core, BuildConfig.VERSION_NAME) else MobileApp(core, BuildConfig.VERSION_NAME) }
            // The app paints every pixel itself from here on: on a TV's small graphics chip, one full screen less each frame.
            if (tv) window.setBackgroundDrawable(null)
            ready = true
        }

        if (tv) WatchNext.watch(this, core) else {
            watchRequests(core)
            SignInNotes.start(this)
        }

        // The profile's language (Settings · Display) wins once someone is signed in with Seedy; without the plugin,
        // the one chosen on this device. A change reloads the activity into it.
        lifecycleScope.launch {
            words.join()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                core.sessions.state.flatMapLatest { s ->
                    val session = (s as? SessionState.SignedIn)?.session
                    if (session?.seedy != null) {
                        session.seedyFlow.map { me -> me?.prefs?.custom?.get("display.language")?.jsonPrimitive?.contentOrNull to true }
                    } else {
                        core.store.data.map { it.lang to false }
                    }
                }.distinctUntilChanged().collect { (pref, fromProfile) ->
                    val lang = I18n.resolve(pref)
                    if (fromProfile && core.store.current().lang != lang.code) core.store.update { it.copy(lang = lang.code) }
                    if (lang != I18n.lang) {
                        I18n.load(this@MainActivity, lang)
                        recreate()
                    }
                }
            }
        }
    }

    /** Phones, while a TV remote is open: the volume keys turn the TV up and down (key repeats too). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (up || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val handler = VolumeKeys.handler
            if (handler != null) {
                if (event.action == KeyEvent.ACTION_DOWN) handler(up)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Phones: a request notification tapped while the app is open; TVs: a card from the home screen's row. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (tv) WatchNextLinks.take(intent) else takeLinks(intent)
    }

    /** Phones: a request notification, or a two-step sign-in request's (Answer, or "Sign-in stopped"). */
    private fun takeLinks(intent: Intent?) {
        RequestLinks.take(this, intent)
        SignInNotes.take(this, intent)
    }

    /**
     * Phones, "Tell me when a request is ready": a 15-minute check per profile signed in here (kept in step with the
     * setting and the profiles), and a look whenever the app comes back.
     */
    private fun watchRequests(core: io.github.arkmind.seedy.core.SeedyCore) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(core.store.data, core.device.flow.map { it.notifyRequests }) { data, on ->
                    data.servers.map { s -> s.id to s.accounts.filter { it.token != null }.map { it.userId } } to on
                }.distinctUntilChanged().collect { (_, on) -> RequestAlerts.schedule(this@MainActivity, core.store.current(), on) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val session = core.sessions.state.filterIsInstance<SessionState.SignedIn>().first().session
                if (core.device.current.notifyRequests) {
                    runCatching { RequestAlerts.check(this@MainActivity, core, session.server, session.account.userId, session.api) }
                }
            }
        }
    }

}

/** A TV, or a box plugged into one. */
internal fun Context.isTelevision(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
