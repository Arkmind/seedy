package io.github.arkmind.seedy.mobile.offline

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.Connectivity
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.player.offline.SmartDownload
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * While signed in: starts the download engine (downloads pick up where they stopped), keeps Smart Download's
 * background pass scheduled, tidies watched downloads, and when the connection goes for a few seconds (outside the
 * player) switches to offline mode if this profile has something saved and Settings › Go offline on its own is on.
 */
@Composable
fun OfflineWatch(core: SeedyCore, session: UserSession, inPlayer: () -> Boolean) {
    val context = LocalContext.current
    val playing by rememberUpdatedState(inPlayer)
    LaunchedEffect(session) {
        OfflineEngine.get(context)
        SmartDownload.schedule(context)
        runCatching { SmartDownload.tidy(context, core, OfflineSync.keyOf(session)) }
        if (core.device.current.smartDownload) SmartDownload.soon(context)
    }
    LaunchedEffect(session) {
        Connectivity.flow(context).collectLatest { online ->
            if (online) return@collectLatest
            delay(4000)
            while (playing()) delay(2000)
            if (core.device.current.offlineAuto && !Connectivity.online(context)) core.sessions.goOffline()
        }
    }
}

/**
 * Board "Android · Back online": "Back online, all synced" and what the server got (marked watched, places kept,
 * watchlist and favorite changes); goes after a few seconds or on ✕.
 */
@Composable
fun BackOnlineNote(modifier: Modifier = Modifier) {
    val sent by OfflineSync.sent.collectAsStateWithLifecycle()
    val s = sent
    LaunchedEffect(s) {
        if (s != null) {
            delay(9000)
            OfflineSync.shown()
        }
    }
    AnimatedVisibility(s != null, modifier, enter = slideInVertically { it / 2 } + fadeIn(), exit = fadeOut()) {
        val summary = s ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(18.dp)
        Row(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().shadow(36.dp, shape).clip(shape).background(SeedyColors.Surface)
                .border(1.dp, SeedyColors.Surface2, shape).padding(start = 14.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(SeedyColors.Ok.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                SIcon(OfflineIcons.Retry, size = 19.dp, color = SeedyColors.Ok, stroke = 2.2f)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SText(t("Back online, all synced"), size = 14.sp, weight = 800, color = SeedyColors.White)
                SText(syncLine(summary, OfflineEngine.peek()?.unfinished() == true), size = 12.sp, lineHeight = 1.45f, color = Color(0xFFB4B4B4))
            }
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(13.dp)).tap { OfflineSync.shown() }, contentAlignment = Alignment.Center) {
                SIcon(WebIcons.Close, size = 18.dp, color = SeedyColors.Text2, stroke = 2.4f)
            }
        }
    }
}

/** "The Pass marked watched, your place in The Quiet Engine and 1 watchlist change. Downloads picked up again." */
fun syncLine(s: OfflineSync.Summary, downloading: Boolean): String {
    val parts = buildList {
        when (s.watched.size) {
            0 -> Unit
            1 -> add(t("{title} marked watched", "title" to s.watched.first()))
            else -> add(tn(s.watched.size, "{n} title marked watched", "{n} titles marked watched"))
        }
        when (s.places.size) {
            0 -> Unit
            1 -> add(t("your place in {title}", "title" to s.places.first()))
            else -> add(tn(s.places.size, "your place in {n} title", "your place in {n} titles"))
        }
        if (s.watchlist > 0) add(tn(s.watchlist, "{n} watchlist change", "{n} watchlist changes"))
        if (s.favorites > 0) add(tn(s.favorites, "{n} favorite change", "{n} favorite changes"))
    }
    val list = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        else -> parts.dropLast(1).joinToString(", ") + " " + t("and") + " " + parts.last()
    }.replaceFirstChar { it.uppercase() }
    val tail = if (downloading) t("Downloads picked up again.") else ""
    return listOf(if (list.isEmpty()) "" else "$list.", tail).filter { it.isNotEmpty() }.joinToString(" ")
}
