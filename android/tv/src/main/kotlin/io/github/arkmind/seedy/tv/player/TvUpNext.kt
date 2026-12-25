package io.github.arkmind.seedy.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.player.nextLine
import io.github.arkmind.seedy.tv.parts.TvButton
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.CountdownRing
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import org.jellyfin.sdk.model.api.BaseItemDto
import java.time.LocalTime

/**
 * Up next on the TV (the web's PlayerUpNext board): a card at the bottom right, over the credits, with the [next]
 * episode, the countdown to it ([left] of [total] s, null without one), Play now (where the remote lands) and Watch
 * credits, which Back does too (the route's). [fraction] is how far the edge bar goes.
 */
@Composable
fun TvUpNext(
    next: BaseItemDto,
    left: Int?,
    total: Int,
    fraction: Float,
    onPlay: () -> Unit,
    onWatchCredits: () -> Unit,
    /** The time "Ends at" counts from (fixed in screenshot tests). */
    now: LocalTime = LocalTime.now(),
    thumb: @Composable BoxScope.() -> Unit = { NextThumb(next) },
) {
    val play = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 96.bp, bottom = 54.bp).width(640.bp)
                .clip(RoundedCornerShape(21.bp)).background(Color(0xF51F1F1F))
                .border(1.bp, Color.White.copy(alpha = .06f), RoundedCornerShape(21.bp))
                .padding(19.bp),
            verticalArrangement = Arrangement.spacedBy(19.bp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(21.bp)) {
                Box(Modifier.width(224.bp).aspectRatio(16f / 9f).clip(RoundedCornerShape(15.bp)).background(Color(0xFF2A3440)), content = thumb)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.bp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.bp)) {
                        if (left != null) CountdownRing(if (total > 0) left.toFloat() / total else 0f, 29.bp)
                        CountLine(left)
                    }
                    SText(next.name.orEmpty(), size = 27.bsp, weight = 800, color = SeedyColors.White, maxLines = 1)
                    SText(nextLine(next, now.plusSeconds((left ?: 0).toLong())), size = 17.bsp, color = SeedyColors.Text2, maxLines = 1)
                }
            }
            // The remote stays on the two buttons.
            Row(
                Modifier.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(13.bp),
            ) {
                TvButton(t("Play now"), onPlay, Modifier.focusRequester(play), icon = WebIcons.Play)
                TvButton(t("Watch credits"), onWatchCredits)
            }
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.bp).background(Color.White.copy(alpha = .12f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(Color.White.copy(alpha = .7f)))
        }
    }
    LaunchedEffect(Unit) { play.focusSoon() }
}

/** "Up next in 12 s", the time in white; "Up next" without a countdown. */
@Composable
private fun CountLine(left: Int?) {
    val style = BaseText.copy(fontSize = 18.bsp, fontWeight = FontWeight(700), color = SeedyColors.TextHero)
    if (left == null) return BasicText(t("Up next"), style = style, maxLines = 1)
    val mark = "\uE000"
    val line = t("Up next in {time}", "time" to mark)
    BasicText(
        buildAnnotatedString {
            append(line.substringBefore(mark))
            withStyle(SpanStyle(fontWeight = FontWeight(800), color = SeedyColors.White, fontFeatureSettings = "tnum")) { append("${left.coerceAtLeast(0)} s") }
            append(line.substringAfter(mark, ""))
        },
        style = style, maxLines = 1,
    )
}
