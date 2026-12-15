package io.github.arkmind.seedy.mobile.twostep

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.arkmind.seedy.mobile.parts.tap
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.icons.TwoStepIcons
import io.github.arkmind.seedy.ui.theme.BaseText
import io.github.arkmind.seedy.ui.theme.LocalAccent
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors

/** The boards' digit well (#1f1f1f with a 1 px #2a2a2a ring). */
internal val Well = Color(0xFF1F1F1F)
internal val WellRing = Color(0xFF2A2A2A)

/** The boards' body grey (#b4b4b4). */
internal val Body = Color(0xFFB4B4B4)

/** Codes and keys: Noto Sans Mono on the boards (the system's monospace here). */
internal val Mono = FontFamily.Monospace

/**
 * The boards' big numbers (Noto Sans Mono 800): the app's Noto Sans with even-width figures, since the system's
 * monospace has no bold.
 */
internal val Numbers = BaseText.copy(fontFeatureSettings = "tnum")

/**
 * The six digit boxes (board Login2FA, at the phone's width): one hidden field holds the code, the boxes show it with
 * the accent ring and caret on the next box while it has the focus; [wrong] rings every box red (Login2FAStates).
 * The 6th digit is the field's own business (the view model sends it).
 */
@Composable
fun CodeBoxes(
    code: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    wrong: Boolean = false,
    enabled: Boolean = true,
    focus: FocusRequester? = null,
    box: Dp = 44.dp,
    height: Dp = 56.dp,
    font: TextUnit = 24.sp,
    /** Draw the focus ring and caret as if focused (screenshot tests). */
    showFocus: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val accent = LocalAccent.current
    BasicTextField(
        value = code,
        onValueChange = onChange,
        // Read-only rather than disabled while a code is checked: disabling drops focus, and the keyboard with it.
        readOnly = !enabled,
        singleLine = true,
        interactionSource = interaction,
        textStyle = BaseText.copy(color = Color.Transparent),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false),
        modifier = modifier.then(if (focus != null) Modifier.focusRequester(focus) else Modifier).semantics { contentDescription = "Code" },
        decorationBox = { inner ->
            Box {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 0 until 6) {
                        if (i == 3) Box(Modifier.padding(horizontal = 2.dp).size(10.dp, 2.dp).clip(RoundedCornerShape(1.dp)).background(SeedyColors.Stroke))
                        val active = (focused || showFocus) && !wrong && i == code.length.coerceAtMost(5) && code.length < 6
                        DigitBox(code.getOrNull(i)?.toString().orEmpty(), active, wrong, box, height, font, accent)
                    }
                }
                Box(Modifier.size(1.dp).alpha(0f)) { inner() }
            }
        },
    )
}

@Composable
private fun DigitBox(digit: String, active: Boolean, wrong: Boolean, w: Dp, h: Dp, font: TextUnit, accent: Color) {
    val shape = RoundedCornerShape(13.dp)
    Box(
        Modifier.size(w, h)
            .drawBehind {
                if (active) {
                    // CSS outline: 2 px, 3 px outside the box.
                    val o = 4.dp.toPx()
                    drawRoundRect(accent, Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(13.dp.toPx() + o), style = Stroke(2.dp.toPx()))
                }
            }
            .clip(shape).background(Well)
            .border(if (wrong) 2.dp else 1.dp, if (wrong) SeedyColors.Danger else WellRing, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (digit.isNotEmpty()) {
            androidx.compose.foundation.text.BasicText(
                digit,
                style = Numbers.copy(fontSize = font, fontWeight = FontWeight(700), color = SeedyColors.White, textAlign = TextAlign.Center),
            )
        } else if (active) {
            Box(Modifier.size(2.dp, h * 0.48f).background(accent))
        }
    }
}

/** The boards' 20 px tick box with its label (the accent square with a dark tick when on). */
@Composable
fun TickRow(label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.tap(role = Role.Checkbox) { onChange(!on) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Tick(on)
        SText(label, Modifier.weight(1f, fill = false), size = 14.sp, color = SeedyColors.Text)
    }
}

@Composable
fun Tick(on: Boolean, size: Dp = 20.dp) {
    val accent = LocalAccent.current
    Box(
        Modifier.size(size).clip(RoundedCornerShape(6.dp))
            .background(if (on) accent else Color.Transparent)
            .then(if (on) Modifier else Modifier.border(1.5.dp, SeedyColors.Stroke, RoundedCornerShape(6.dp))),
        contentAlignment = Alignment.Center,
    ) {
        if (on) SIcon(TwoStepIcons.Check, size = size * 0.7f, color = SeedyColors.InkInverse)
    }
}

/** A 52 px button of the two-step pages: light ([primary]), dark, or outlined red ([danger]). */
@Composable
fun StepButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    radius: Dp = 14.dp,
) {
    val shape = RoundedCornerShape(radius)
    val bg = when {
        danger -> Color.Transparent
        !enabled -> Color(0xFF232323)
        primary -> SeedyColors.Inverse
        else -> Color(0xFF242424)
    }
    val ink = when {
        danger -> SeedyColors.Danger
        !enabled -> Color(0xFF6A6A6A)
        primary -> SeedyColors.InkInverse
        else -> SeedyColors.White
    }
    Box(
        modifier.height(height).clip(shape).background(bg)
            .then(if (danger) Modifier.border(1.5.dp, SeedyColors.Danger.copy(alpha = .5f), shape) else Modifier)
            .tap(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        SText(label, size = 15.sp, weight = if (primary || danger) 800 else 700, color = ink, maxLines = 1)
    }
}

/** A pill button inside a card ("Replace", "Send a test"): dark, or plain text when [plain]. */
@Composable
fun PillButton(label: String, onClick: () -> Unit, plain: Boolean = false, color: Color = SeedyColors.White, enabled: Boolean = true) {
    Box(
        Modifier.height(36.dp).clip(RoundedCornerShape(11.dp)).then(if (plain) Modifier else Modifier.background(Color(0xFF242424)))
            .tap(enabled = enabled, onClick = onClick).padding(horizontal = if (plain) 10.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        SText(label, size = 13.sp, weight = 800, color = if (plain && color == SeedyColors.White) SeedyColors.TextHero else color, maxLines = 1)
    }
}

/** An icon in a 38 px dark tile (the boards' option rows). */
@Composable
fun IconTile(icon: io.github.arkmind.seedy.ui.icons.IconDef, tint: Color = SeedyColors.White, bg: Color = Color(0xFF242424), size: Dp = 38.dp, iconSize: Dp = 18.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(11.dp)).background(bg), contentAlignment = Alignment.Center) {
        SIcon(icon, size = iconSize, color = tint)
    }
}

/** "Step 1 of 3" with its three dots, the current one a 16 px bar. */
@Composable
fun StepKicker(step: Int, of: String, total: Int = 3) {
    val accent = SeedyColors.White
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SText(of, size = 12.sp, weight = 800, tracking = 0.08f, uppercase = true, color = SeedyColors.Text3)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 1..total) {
                Box(Modifier.size(if (i == step) 16.dp else 5.dp, 5.dp).clip(CircleShape).background(if (i == step) accent else SeedyColors.Stroke))
            }
        }
    }
}

/** A row's dot and line in the recent sign-ins (green when it went through, red when it didn't). */
@Composable
fun RowScope.DotLine(text: String, ok: Boolean) {
    // On the first line's middle when the text wraps.
    Box(Modifier.padding(top = 6.dp).size(6.dp).clip(CircleShape).background(if (ok) SeedyColors.Ok else SeedyColors.Danger))
    SText(text, Modifier.weight(1f, fill = false).padding(start = 6.dp), size = 12.sp, color = if (ok) SeedyColors.Ok else SeedyColors.Danger)
}

/** Seconds as the countdown pill shows them: "0:48", "4:59". */
fun clockLeft(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
