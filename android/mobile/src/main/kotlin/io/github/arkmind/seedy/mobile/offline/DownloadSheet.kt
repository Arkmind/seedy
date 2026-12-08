package io.github.arkmind.seedy.mobile.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.arkmind.seedy.core.format.runtime
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import io.github.arkmind.seedy.core.offline.OfflineText
import io.github.arkmind.seedy.mobile.browse.BottomSheet
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.mobile.settings.BoardSwitch
import io.github.arkmind.seedy.player.offline.DownloadQuality
import io.github.arkmind.seedy.player.offline.OfflineDownloads
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.LocalCore
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import org.jellyfin.sdk.model.api.BaseItemDto

/**
 * What the Download sheet offers. A show: its season's coming episodes ([next], the first three of [rest]) or a
 * pick from [all] (what isn't on the phone yet). A movie or one episode: [single], and only the quality to choose.
 */
class DownloadChoice(
    val name: String,
    val sub: String?,
    val next: List<BaseItemDto> = emptyList(),
    val rest: List<BaseItemDto> = emptyList(),
    val all: List<BaseItemDto> = emptyList(),
    val single: List<BaseItemDto>? = null,
)

private enum class Pick { Next, Rest, Choose }

/** Wi-Fi (or another network that doesn't count data) right now; null without a connection. */
fun unmetered(context: Context): Boolean? {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return null
    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

/**
 * Board "Android · Download sheet": which episodes (Next 3, Rest of season, Choose), the quality with each one's
 * size, Only on Wi-Fi (Settings · Downloads' own switch), and the room it takes on the phone.
 */
@Composable
fun DownloadSheet(choice: DownloadChoice, onDownload: (List<BaseItemDto>, DownloadQuality) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val core = checkNotNull(LocalCore.current)
    val session = currentSession()
    val device by core.device.flow.collectAsStateWithLifecycle()
    val accent = LocalAccent.current
    val series = choice.single == null
    var pick by remember { mutableStateOf(if (choice.next.isEmpty() && choice.rest.isEmpty()) Pick.Choose else Pick.Next) }
    var chosen by remember { mutableStateOf(choice.next.map { it.id }.toSet()) }
    var quality by remember { mutableStateOf(DownloadQuality.of(device.downloadQuality)) }
    val items = when {
        !series -> choice.single.orEmpty()
        pick == Pick.Next -> choice.next
        pick == Pick.Rest -> choice.rest
        else -> choice.all.filter { it.id in chosen }
    }
    // Each quality's size for what's picked (the files' sizes and rates come with them, or are asked for once).
    var sized by remember { mutableStateOf<Map<java.util.UUID, BaseItemDto>>(emptyMap()) }
    LaunchedEffect(choice) {
        val every = (choice.single.orEmpty() + choice.rest + choice.all).distinctBy { it.id }
        sized = OfflineDownloads.withSources(session, every).associateBy { it.id }
    }
    val full = items.map { sized[it.id] ?: it }
    fun bytes(q: DownloadQuality) = full.sumOf { OfflineDownloads.bytes(it, q) }
    var storage by remember { mutableStateOf<OfflineEngine.Storage?>(null) }
    LaunchedEffect(Unit) { storage = OfflineEngine.get(context).storage() }
    val wifi = remember { unmetered(context) }

    BottomSheet(onDismiss = onDismiss) {
        val bottom = max(30.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 14.dp)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF242424)), contentAlignment = Alignment.Center) {
                    SIcon(WebIcons.Download, size = 22.dp, color = SeedyColors.White, stroke = 2.2f)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SText(t("Download {title}", "title" to choice.name), size = 20.sp, weight = 800, color = SeedyColors.White, maxLines = 2)
                    if (!choice.sub.isNullOrEmpty()) SText(choice.sub, size = 13.sp, color = SeedyColors.Text2, maxLines = 2)
                }
            }
            if (series) {
                Label(t("Episodes"))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(SeedyColors.Surface).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    val options = buildList {
                        if (choice.next.isNotEmpty()) add(Pick.Next to tn(choice.next.size, "Next episode", "Next {n}"))
                        if (choice.rest.size > choice.next.size) add(Pick.Rest to t("Rest of season · {n}", "n" to choice.rest.size))
                        add(Pick.Choose to t("Choose"))
                    }
                    for ((p, label) in options) {
                        val on = p == pick
                        Box(
                            Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (on) SeedyColors.Inverse else Color.Transparent)
                                .tap(role = Role.RadioButton) { pick = p }.padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) { SText(label, size = 13.sp, weight = if (on) 800 else 600, color = if (on) SeedyColors.InkInverse else SeedyColors.TextHero, maxLines = 1) }
                    }
                }
                if (pick == Pick.Choose) {
                    Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (choice.all.isEmpty()) SText(t("Every episode of this season is on this phone."), Modifier.padding(4.dp), size = 13.sp, color = SeedyColors.Text2)
                        for (ep in choice.all) {
                            val on = ep.id in chosen
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                                    .tap(role = Role.Checkbox) { chosen = if (on) chosen - ep.id else chosen + ep.id }.padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Tick(on)
                                SText("${ep.indexNumber ?: ""} · ${ep.name.orEmpty()}", Modifier.weight(1f), size = 14.sp, weight = 700, color = SeedyColors.White, maxLines = 1)
                                SText(ep.runtime, size = 12.sp, color = SeedyColors.Text3)
                            }
                        }
                    }
                }
            }
            Label(t("Quality"))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val picture = OfflineDownloads.pictureLabel(full.firstOrNull())
                for (q in DownloadQuality.entries) {
                    val on = q == quality
                    val sub = when (q) {
                        DownloadQuality.Saver -> t("{res} · fine on a phone", "res" to OfflineDownloads.keptResolution(full.firstOrNull(), q))
                        DownloadQuality.High -> t("{res} · good on a tablet", "res" to OfflineDownloads.keptResolution(full.firstOrNull(), q))
                        DownloadQuality.Original -> picture?.let { t("{picture} · as on the server", "picture" to it) } ?: t("As on the server")
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (on) SeedyColors.Surface else SeedyColors.Row)
                            .then(if (on) Modifier.border(2.dp, accent, RoundedCornerShape(14.dp)) else Modifier)
                            .tap(role = Role.RadioButton) { quality = q }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Radio(on)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            SText(OfflineText.quality(q.key), size = 15.sp, weight = 700, color = SeedyColors.White)
                            SText(sub, size = 12.sp, color = SeedyColors.Text3)
                        }
                        val b = bytes(q)
                        if (b > 0) SText(OfflineText.size(b), size = 13.sp, weight = 700, color = if (on) SeedyColors.White else SeedyColors.Text2)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SText(t("Only on Wi-Fi"), size = 14.sp, weight = 700, color = SeedyColors.White)
                    val line = when {
                        wifi == null -> t("It starts once you're back online")
                        device.downloadWifiOnly && wifi -> t("You're on Wi-Fi, so it starts now")
                        device.downloadWifiOnly -> t("You're on mobile data, so it waits for Wi-Fi")
                        wifi -> t("It starts now")
                        else -> t("It starts now, on mobile data")
                    }
                    SText(line, size = 12.sp, color = SeedyColors.Text3)
                }
                BoardSwitch(device.downloadWifiOnly, { v -> core.device.update { it.copy(downloadWifiOnly = v) } })
            }
            storage?.let { s -> RoomBar(s, bytes(quality)) }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(15.dp)).background(Color(0xFF262626)).tap(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { SText(t("Cancel"), size = 15.sp, weight = 700, color = SeedyColors.White) }
                val enabled = items.isNotEmpty()
                Row(
                    Modifier.weight(1.6f).height(52.dp).clip(RoundedCornerShape(15.dp)).background(if (enabled) SeedyColors.Inverse else SeedyColors.Surface2)
                        .tap(enabled = enabled) { onDownload(items, quality) },
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = if (enabled) SeedyColors.InkInverse else SeedyColors.Text3
                    SIcon(WebIcons.Download, size = 20.dp, color = ink, stroke = 2.4f)
                    SText(if (series) tn(items.size, "Download {n} episode", "Download {n} episodes") else t("Download"), size = 15.sp, weight = 800, color = ink, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    SText(text, Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp), size = 12.sp, weight = 800, tracking = 0.1f, color = SeedyColors.Text3, uppercase = true)
}

/** The sheet's radio: a grey ring, or the accent ring around a dark dot. */
@Composable
private fun Radio(on: Boolean) {
    val accent = LocalAccent.current
    Box(
        Modifier.size(20.dp).clip(CircleShape).background(if (on) accent else Color.Transparent)
            .then(if (on) Modifier else Modifier.border(2.dp, Color(0xFF5A5A5A), CircleShape)),
        contentAlignment = Alignment.Center,
    ) { if (on) Box(Modifier.size(8.dp).clip(CircleShape).background(SeedyColors.InkInverse)) }
}

/** A tick box: the accent square with a dark check, or a grey outline. */
@Composable
fun Tick(on: Boolean, enabled: Boolean = true) {
    val accent = LocalAccent.current
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (on) (if (enabled) accent else SeedyColors.Stroke) else Color.Transparent)
            .then(if (on) Modifier else Modifier.border(2.dp, Color(0xFF5A5A5A), RoundedCornerShape(6.dp))),
        contentAlignment = Alignment.Center,
    ) { if (on) SIcon(WebIcons.Check, size = 14.dp, color = SeedyColors.InkInverse, stroke = 3f) }
}

/** The phone's room: Seedy's downloads, this one, other apps, what's free; "Uses 4.2 GB · 31 GB left on this phone". */
@Composable
private fun RoomBar(s: OfflineEngine.Storage, adding: Long) {
    val accent = LocalAccent.current
    val total = s.total.coerceAtLeast(1).toFloat()
    val others = (s.total - s.free - s.seedy).coerceAtLeast(0)
    val fits = adding <= s.free
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val parts = listOf(s.seedy to SeedyColors.Inverse, adding.coerceAtMost(s.free) to accent, others to Color(0xFF5A5A5A))
            for ((bytes, color) in parts) if (bytes > 0) Box(Modifier.weight((bytes / total).coerceAtLeast(0.008f)).fillMaxHeight().background(color))
            Box(Modifier.weight(((s.free - adding).coerceAtLeast(0) / total).coerceAtLeast(0.008f)).fillMaxHeight().background(SeedyColors.Surface2))
        }
        SText(
            if (fits) t("Uses {size} · {free} left on this phone", "size" to OfflineText.size(adding), "free" to OfflineText.size(s.free))
            else t("Needs {size}, only {free} left on this phone", "size" to OfflineText.size(adding), "free" to OfflineText.size(s.free)),
            size = 12.sp, color = if (fits) SeedyColors.Text2 else SeedyColors.Danger,
        )
    }
}
