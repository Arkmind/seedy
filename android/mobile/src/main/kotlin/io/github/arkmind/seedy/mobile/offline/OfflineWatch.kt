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
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.core.session.UserSession
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.player.offline.OfflineWatch as OfflineEngineWatch
import io.github.arkmind.seedy.ui.icons.OfflineIcons
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.delay

/** While signed in: downloads, Smart Download and going offline on their own ([OfflineEngineWatch]). */
@Composable
fun OfflineWatch(core: SeedyCore, session: UserSession, inPlayer: () -> Boolean) {
    val context = LocalContext.current
    val playing by rememberUpdatedState(inPlayer)
    LaunchedEffect(session) { OfflineEngineWatch.run(context, core, session) { playing() } }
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
                SText(OfflineText.backOnline(summary, OfflineEngine.peek()?.unfinished() == true), size = 12.sp, lineHeight = 1.45f, color = Color(0xFFB4B4B4))
            }
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(13.dp)).tap { OfflineSync.shown() }, contentAlignment = Alignment.Center) {
                SIcon(WebIcons.Close, size = 18.dp, color = SeedyColors.Text2, stroke = 2.4f)
            }
        }
    }
}
