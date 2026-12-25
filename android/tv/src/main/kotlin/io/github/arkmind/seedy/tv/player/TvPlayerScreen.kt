package io.github.arkmind.seedy.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.media3.common.text.Cue
import io.github.arkmind.seedy.core.format.clock
import io.github.arkmind.seedy.core.format.duration
import io.github.arkmind.seedy.core.format.hourMinute
import io.github.arkmind.seedy.core.format.join
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.player.PlayerClock
import io.github.arkmind.seedy.player.PlayerState
import io.github.arkmind.seedy.core.settings.ResolvedStyle
import io.github.arkmind.seedy.ui.components.SubtitleLine
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusRing
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.SeekGlyph
import io.github.arkmind.seedy.ui.components.rememberNow
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSegmentType
import java.time.LocalTime

/** The TV player's tools, in the board's order. */
enum class TvTool { Subtitles, Audio, Chapters, Episodes, Settings }

internal object TvPlayerIcons {
    val Audio = IconDef(2f, "M4 10v4M8 7v10", "M12 4v16", "M16 8v8M20 11v2")
    val Chapters = IconDef(2f, "M9 6h11M9 12h11M9 18h11", "M4 6h.01M4 12h.01", "M4 18h.01")
    val Settings = IconDef(2f, "M4 7h9M17 7h3", "M4 17h3M11 17h9", "M15 5a2 2 0 1 1 0 4a2 2 0 1 1 0-4zM9 15a2 2 0 1 1 0 4a2 2 0 1 1 0-4z")

    /* The settings panel's rows. */
    val Quality = IconDef(2f, "M3 6h18v12H3z", "M7 10v4M11 10v4M15 10h2v4h-2")
    val Picture = IconDef(2f, "M4 9V4h5M20 9V4h-5", "M4 15v5h5M20 15v5h-5")
    val ChapterList = IconDef(2f, "M9 6h11M9 12h11M9 18h11", "M4 6h.01M4 12h.01M4 18h.01")
    val Info = IconDef(2f, "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z", "M12 11v5M12 8h.01")
}

/** What the TV player's controls do. */
class TvPlayerActions(
    val onPlayPause: () -> Unit,
    val onSeekBy: (Long) -> Unit,
    val onSkip: () -> Unit,
    val onNext: () -> Unit,
    val onTool: (TvTool) -> Unit,
    /** Any key the controls handled: keeps them on screen. */
    val onActivity: () -> Unit,
)

/** Where the remote lands when the controls appear. */
class TvPlayerFocus {
    val skip = FocusRequester()
    val play = FocusRequester()
    val scrubber = FocusRequester()
    /** The tool buttons, so the remote goes back to the one whose panel just closed. */
    val tools: Map<TvTool, FocusRequester> = TvTool.entries.associateWith { FocusRequester() }
}

/**
 * Board "Android TV · Player": the title and the stream's pill on top, subtitles, then the episode's name with
 * Skip intro, the scrubber, the times and the transport and tool buttons. [time] changes several times a second: only
 * what shows it asks for it, so a tick draws the scrubber and not the screen.
 */
@Composable
fun TvPlayerScreen(
    state: PlayerState,
    time: () -> PlayerClock,
    controls: Boolean,
    seekBack: Int,
    seekForward: Int,
    actions: TvPlayerActions,
    focus: TvPlayerFocus,
    video: @Composable () -> Unit,
    subtitleSize: TextUnit = 40.bsp,
    /** Settings · Subtitles › how they look on this TV (null: the player board's look). */
    look: ResolvedStyle? = null,
    /** The time "Ends at" counts from (fixed in screenshot tests). */
    now: () -> LocalTime = LocalTime::now,
    /** A panel is open: subtitles step aside for it. */
    panelOpen: Boolean = false,
    /** The Up next card is up: subtitles sit above it, as they do above the controls. */
    cardUp: Boolean = false,
    /** Skip is up by itself, without the controls ([rememberSkipAlone]). */
    skipAlone: Boolean = false,
    /** Styled subtitles (libass) over the video, dialogue kept this far above the bottom edge (the controls). */
    styledSubtitles: @Composable (clear: androidx.compose.ui.unit.Dp) -> Unit = {},
    panel: @Composable () -> Unit = {},
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        video()
        if (controls) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.75f), 0.4f to Color(0x000A0A0A))))
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.62f)
                    .background(Brush.verticalGradient(listOf(Color(0x000A0A0A), Color.Black.copy(alpha = 0.85f)))),
            )
        }
        if (!panelOpen) {
            val covered = controls || cardUp
            styledSubtitles(if (covered && (look == null || look.position == "lifted")) 400.bp else 0.bp)
            if (look != null) LookSubtitles(state, look, if (covered && look.position == "lifted") 400.bp else 96.bp)
            else Subtitles(state, if (covered) 400.bp else 96.bp, subtitleSize)
        }
        if (controls) {
            Controls(state, time, seekBack, seekForward, actions, focus, now)
        } else if (skipAlone && state.skip != null) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 96.bp, bottom = SkipBottom.bp)) { SkipButton(state, actions.onSkip, focus.skip) }
        }
        panel()
    }
}

@Composable
private fun Controls(
    state: PlayerState,
    time: () -> PlayerClock,
    seekBack: Int,
    seekForward: Int,
    actions: TvPlayerActions,
    focus: TvPlayerFocus,
    now: () -> LocalTime,
) {
    val item = state.item
    // Skip goes with the remote on it when what it skips is over, or Left went back before it: Pause has the remote then.
    var held by remember { mutableStateOf(false) }
    val skippable by rememberUpdatedState(state.skip != null)
    LaunchedEffect(focus) {
        snapshotFlow { skippable }.drop(1).collectLatest {
            withFrameNanos { }
            if (!it && !held) focus.play.focusSoon()
        }
    }
    Box(Modifier.fillMaxSize().onFocusChanged { held = it.hasFocus }) {
        Row(
            Modifier.fillMaxWidth().padding(start = 96.bp, end = 96.bp, top = 54.bp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.bp)) {
                SText(if (state.live) io.github.arkmind.seedy.core.livetv.LiveTv.cleanName(item?.name.orEmpty()) else item?.seriesName ?: item?.name.orEmpty(), size = 20.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                if (item?.type == BaseItemKind.EPISODE) {
                    SText(t("Season {s} · Episode {e}", "s" to (item.parentIndexNumber ?: 0), "e" to (item.indexNumber ?: 0)), size = 17.bsp, color = SeedyColors.Text2)
                }
            }
            if (state.streamLabel.isNotEmpty()) {
                Row(
                    Modifier.height(42.bp).clip(RoundedCornerShape(999.bp)).background(SeedyColors.Tray).padding(horizontal = 16.bp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.bp),
                ) {
                    Box(Modifier.size(8.bp).background(SeedyColors.Ok, CircleShape))
                    SText(streamLabel(state.streamLabel), size = 16.bsp, weight = 700, color = SeedyColors.TextHero, maxLines = 1)
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 96.bp, end = 96.bp, bottom = 54.bp),
            verticalArrangement = Arrangement.spacedBy(14.bp),
        ) {
            Row(Modifier.fillMaxWidth().padding(bottom = 16.bp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(24.bp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.bp)) {
                    if (state.live) {
                        SText(
                            t("Live · {channel}", "channel" to io.github.arkmind.seedy.core.livetv.LiveTv.cleanName(item?.name.orEmpty())),
                            size = 17.bsp, weight = 700, tracking = 0.08f, color = Color(0xFFFF5C5C), uppercase = true, maxLines = 1,
                        )
                    } else if (item?.type == BaseItemKind.EPISODE) {
                        SText(
                            "${item.seriesName.orEmpty()} · S${item.parentIndexNumber ?: 0} E${item.indexNumber ?: 0}",
                            size = 17.bsp, weight = 700, tracking = 0.08f, color = SeedyColors.Text2, uppercase = true, maxLines = 1,
                        )
                    }
                    SText(if (state.live) state.program?.name ?: item?.name.orEmpty() else item?.name.orEmpty(), size = 48.bsp, weight = 800, lineHeight = 1.05f, color = SeedyColors.White, maxLines = 1)
                    if (state.live) SText(liveLine(state), size = 18.bsp, color = SeedyColors.Text2) else EndsLine(state.speed, time, now)
                }
                if (state.skip != null) SkipButton(state, actions.onSkip, focus.skip)
            }
            if (state.live) {
                val p = state.program
                Box(Modifier.fillMaxWidth().height(32.bp), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth().height(10.bp).clip(RoundedCornerShape(5.bp)).background(Color.White.copy(alpha = 0.2f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(io.github.arkmind.seedy.core.livetv.LiveTv.fraction(p, rememberNow())).background(Color(0xFFD63C3C)))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TimeText(io.github.arkmind.seedy.core.livetv.LiveTv.clockOf(p?.startDate))
                    TimeText(io.github.arkmind.seedy.core.livetv.LiveTv.clockOf(p?.endDate))
                }
            } else {
                Scrubber(state, time, seekBack, seekForward, actions, focus.scrubber)
                Times(time)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.bp), verticalAlignment = Alignment.CenterVertically) {
                    TvPressable(actions.onPlayPause, Modifier.focusRequester(focus.play)) { focused ->
                        Box(
                            Modifier.size(68.bp).focusRing(focused, radius = 17.bp, gap = 4.bp, ring = 5.bp, gapColor = Color.Black)
                                .clip(RoundedCornerShape(17.bp)).background(SeedyColors.Inverse),
                            contentAlignment = Alignment.Center,
                        ) { SIcon(if (state.playing || state.wantsPlay) WebIcons.Pause else WebIcons.Play, size = 28.bp, color = SeedyColors.InkInverse) }
                    }
                    if (!state.live) {
                        ToolButton({ actions.onSeekBy(-seekBack * 1000L) }) { ink -> SeekGlyph(back = true, seconds = seekBack, size = 34.bp, color = ink) }
                        ToolButton({ actions.onSeekBy(seekForward * 1000L) }) { ink -> SeekGlyph(back = false, seconds = seekForward, size = 34.bp, color = ink) }
                    }
                    if (state.next != null) ToolButton(actions.onNext) { ink -> SIcon(WebIcons.NextEpisode, size = 30.bp, color = ink) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.bp), verticalAlignment = Alignment.CenterVertically) {
                    @Composable
                    fun Tool(tool: TvTool, icon: IconDef, dot: Boolean = false) =
                        ToolButton({ actions.onTool(tool) }, Modifier.focusRequester(focus.tools.getValue(tool)), dot = dot) { ink -> SIcon(icon, size = 30.bp, color = ink) }
                    Tool(TvTool.Subtitles, AppIcons.Tracks, dot = state.subtitleIndex >= 0)
                    if (state.audio.size > 1) Tool(TvTool.Audio, TvPlayerIcons.Audio)
                    if (!item?.chapters.isNullOrEmpty()) Tool(TvTool.Chapters, TvPlayerIcons.Chapters)
                    if (item?.type == BaseItemKind.EPISODE) Tool(TvTool.Episodes, AppIcons.PlayerEpisodes)
                    Tool(TvTool.Settings, TvPlayerIcons.Settings)
                }
            }
        }
    }
}

/** "Direct play · 4K HDR10 · 5.1", in the viewer's language. */
private fun streamLabel(label: String): String =
    label.split(" · ").joinToString(" · ") { part -> if (part in setOf("Direct play", "Direct stream", "Transcoding", "Stereo", "Mono")) t(part) else part }

/** "Ends at 22:41 · 50 min left" (allowing for the playback speed). */
@Composable
private fun EndsLine(speed: Float, time: () -> PlayerClock, now: () -> LocalTime) {
    val c = time()
    val leftMs = ((c.durationMs - c.positionMs) / speed.coerceAtLeast(0.25f)).toLong().coerceAtLeast(0)
    val ends = hourMinute(now().plusSeconds(leftMs / 1000))
    SText(join(t("Ends at {time}", "time" to ends), t("{time} left", "time" to duration(leftMs / 1000.0))), size = 18.bsp, color = SeedyColors.Text2)
}

/** How far in, and how long it is, under the scrubber's ends. */
@Composable
private fun Times(time: () -> PlayerClock) {
    val c = time()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TimeText(clock(c.positionMs))
        TimeText(clock(c.durationMs))
    }
}

/** A live programme's line: "20:45 – 22:45 · 55 min left". */
@Composable
private fun liveLine(state: PlayerState): String {
    val p = state.program ?: return ""
    return join(io.github.arkmind.seedy.core.livetv.LiveTv.timeRange(p), io.github.arkmind.seedy.core.livetv.LiveTv.leftLabel(p, rememberNow()))
}

@Composable
private fun ToolButton(onClick: () -> Unit, modifier: Modifier = Modifier, dot: Boolean = false, icon: @Composable (Color) -> Unit) {
    TvPressable(onClick, modifier) { focused ->
        Box(
            Modifier.size(64.bp).clip(RoundedCornerShape(17.bp)).background(if (focused) SeedyColors.Inverse else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            icon(if (focused) SeedyColors.InkInverse else SeedyColors.Inverse)
            if (dot) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.bp).size(7.bp).background(LocalAccent.current, CircleShape))
        }
    }
}

/** Skip by itself is where the controls have it: it doesn't move when they come up, and most subtitles fit under it. */
private const val SkipBottom = 236

@Composable
private fun SkipButton(state: PlayerState, onSkip: () -> Unit, requester: FocusRequester) {
    val label = when (state.skip?.type) {
        MediaSegmentType.INTRO -> t("Skip intro")
        MediaSegmentType.RECAP, MediaSegmentType.PREVIEW -> t("Skip recap")
        MediaSegmentType.OUTRO -> t("Skip credits")
        else -> t("Skip")
    }
    TvPressable(onSkip, Modifier.focusRequester(requester)) { focused ->
        Row(
            Modifier.height(64.bp).focusRing(focused, radius = 17.bp, gap = 4.bp, ring = 5.bp, gapColor = Color.Black)
                .clip(RoundedCornerShape(17.bp)).background(SeedyColors.Inverse).padding(horizontal = 38.bp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.bp),
        ) {
            SText(label, size = 21.bsp, weight = 800, color = SeedyColors.InkInverse)
            SIcon(WebIcons.Skip, size = 26.bp, color = SeedyColors.InkInverse, stroke = 2.4f)
        }
    }
}

/**
 * The 10 px scrubber with the intro and credits in the accent and the chapters marked. With the remote on it, left
 * and right move back and forward. The time is only read while placing and drawing: nothing is composed again for it.
 */
@Composable
private fun Scrubber(state: PlayerState, time: () -> PlayerClock, seekBack: Int, seekForward: Int, actions: TvPlayerActions, requester: FocusRequester) {
    val accent = LocalAccent.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(32.bp).focusRequester(requester)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { actions.onSeekBy(-seekBack * 1000L); true }
                    Key.DirectionRight -> { actions.onSeekBy(seekForward * 1000L); true }
                    Key.DirectionCenter, Key.Enter -> { actions.onPlayPause(); true }
                    else -> false
                }
            }
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        val bar = if (focused) 14.bp else 10.bp
        Box(
            Modifier.fillMaxWidth().height(bar).clip(RoundedCornerShape(bar / 2)).background(Color.White.copy(alpha = 0.2f))
                .drawBehind {
                    val c = time()
                    val duration = c.durationMs.coerceAtLeast(1)
                    drawRect(Color.White.copy(alpha = 0.34f), size = size.copy(width = size.width * (c.bufferedMs.toFloat() / duration).coerceIn(0f, 1f)))
                    for (s in state.segments) {
                        if (s.type !in setOf(MediaSegmentType.INTRO, MediaSegmentType.OUTRO, MediaSegmentType.RECAP)) continue
                        val a = (s.startTicks / 10_000f) / duration
                        val b = (s.endTicks / 10_000f) / duration
                        drawRect(accent.copy(alpha = if (s.type == MediaSegmentType.OUTRO) 0.45f else 0.6f), Offset(size.width * a, 0f), size.copy(width = size.width * (b - a)))
                    }
                    drawRect(Color.White, size = size.copy(width = size.width * c.fraction))
                    for (chapter in state.item?.chapters.orEmpty()) {
                        val at = (chapter.startPositionTicks / 10_000f) / duration
                        if (at > 0.01f && at < 0.995f) drawRect(Color(0xFF0A0A0A), Offset(size.width * at, 0f), size.copy(width = 4.bp.toPx()))
                    }
                },
        )
        val knob = if (focused) 26.bp else 20.bp
        Box(
            Modifier.offset { IntOffset((w * time().fraction - knob / 2).roundToPx(), 0) }.size(knob)
                .drawBehind { drawCircle(Color.White.copy(alpha = 0.18f), radius = size.minDimension / 2 + 7.bp.toPx()) }
                .background(Color.White, CircleShape),
        )
    }
}

@Composable
private fun TimeText(text: String) {
    BasicText(text, style = BaseText.copy(fontSize = 18.bsp, fontWeight = FontWeight(600), color = SeedyColors.Text, fontFeatureSettings = "tnum"))
}

/** The file's picture subtitles (PGS, DVD) where it places them, else [bottomGap] above the bottom edge. */
@Composable
private fun BoxWithConstraintsScope.PictureCues(cues: List<Cue>, bottomGap: Dp) {
    val w = maxWidth
    val h = maxHeight
    for (cue in cues) {
        val bitmap = cue.bitmap ?: continue
        val width = if (cue.size > 0f) w * cue.size else w * 0.5f
        val height = if (cue.bitmapHeight > 0f) h * cue.bitmapHeight else width * (bitmap.height.toFloat() / bitmap.width)
        val x = if (cue.position >= 0f) w * cue.position - width * (if (cue.positionAnchor == 1) 0.5f else if (cue.positionAnchor == 2) 1f else 0f) else (w - width) / 2
        val y = if (cue.line >= 0f && cue.lineType == 0) h * cue.line else h - height - bottomGap
        androidx.compose.foundation.Image(bitmap.asImageBitmap(), null, Modifier.offset(x, y).size(width, height))
    }
}

/** Subtitles in this TV's look (Settings · Subtitles): [bottom] above the bottom edge, or at the top. */
@Composable
private fun LookSubtitles(state: PlayerState, look: ResolvedStyle, bottom: androidx.compose.ui.unit.Dp) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        PictureCues(state.pictureCues, 48.bp)
        if (state.lines.isNotEmpty()) {
            val size = when (look.size) {
                "small" -> 32.bsp
                "large" -> 48.bsp
                "xlarge" -> 56.bsp
                else -> 40.bsp
            }
            val place = if (look.position == "top") Modifier.align(Alignment.TopCenter).padding(top = 96.bp) else Modifier.align(Alignment.BottomCenter).padding(bottom = bottom)
            SubtitleLine(
                state.lines.joinToString("\n"), look, size, place.fillMaxWidth(0.8f).widthIn(max = 1600.bp), preview = false,
                boardPx = androidx.compose.ui.platform.LocalDensity.current.density / 2,
            )
        }
    }
}

/** Text subtitles, [bottom] above the screen's bottom edge; picture subtitles where the file puts them. */
@Composable
private fun Subtitles(state: PlayerState, bottom: androidx.compose.ui.unit.Dp, size: TextUnit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        PictureCues(state.pictureCues, 48.bp)
        if (state.lines.isNotEmpty()) {
            BasicText(
                state.lines.joinToString("\n"),
                Modifier.align(Alignment.BottomCenter).padding(bottom = bottom).fillMaxWidth(0.8f).widthIn(max = 1600.bp),
                style = BaseText.copy(
                    fontSize = size, fontWeight = FontWeight(600), color = Color.White, textAlign = TextAlign.Center, lineHeight = 1.3.em,
                    shadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(0f, 3f), blurRadius = 10f),
                ),
            )
        }
    }
}
