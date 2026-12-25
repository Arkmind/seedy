package io.github.arkmind.seedy.core

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import io.github.arkmind.seedy.core.data.AppStore
import io.github.arkmind.seedy.core.data.DevicePrefs
import io.github.arkmind.seedy.core.offline.OfflineIndex
import io.github.arkmind.seedy.core.server.Servers
import io.github.arkmind.seedy.core.session.Sessions
import io.github.arkmind.seedy.core.session.SignIn
import io.github.arkmind.seedy.core.session.ServerReach
import io.github.arkmind.seedy.core.session.TitleLanguage
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import java.util.concurrent.TimeUnit

/** The app's long-lived parts, created once by the Application. */
class SeedyCore(context: Context, appVersion: String) {
    val context: Context = context.applicationContext

    /**
     * The connections everything shares: the server's API below, and the pictures (SeedyApp's image loader), so the first
     * poster needs no handshake of its own. Enough idle ones are kept for a page's worth of requests to a server without
     * HTTP/2.
     */
    val http: OkHttpClient = OkHttpClient.Builder().connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES)).build()

    /** The API's client: Home asks for a dozen rows at once, more than the five OkHttp sends a server by default. */
    private val apiHttp = OkHttpFactory(
        http.newBuilder().dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 })
            .addInterceptor(ServerReach.interceptor).addInterceptor(TitleLanguage).build(),
    )
    val jellyfin = createJellyfin {
        this.context = context.applicationContext
        clientInfo = ClientInfo(name = clientName(context), version = appVersion)
        apiClientFactory = apiHttp
        socketConnectionFactory = apiHttp
    }
    val store = AppStore(context.applicationContext)
    /** Settings marked "This phone" / "This TV". */
    val device = DevicePrefs.get(context)
    val servers = Servers(jellyfin, store)
    /** The titles each profile keeps for offline viewing. */
    val offline = OfflineIndex(context.applicationContext)
    val sessions = Sessions(context.applicationContext, jellyfin, store, offline)
    val signIn = SignIn(sessions)
}

/** The app's name on the server (Devices, Statistics): the TV and phone apps are told apart there. */
private fun clientName(context: Context): String = if (context.isTelevision()) "Seedy for Android TV" else "Seedy for Android"

/** A TV, or a box plugged into one. */
fun Context.isTelevision(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
