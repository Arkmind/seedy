package io.github.arkmind.seedy.tv.search

import android.view.KeyCharacterMap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.i18n.Lang
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.tv.parts.TvPressable
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.IconDef
import io.github.arkmind.seedy.ui.icons.SIcon
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors

/** The letters where the language's keyboards have them, with ' and -: 28 characters, ten to a row. */
enum class TvLetters(internal val keys: String) {
    Azerty("azertyuiopqsdfghjklmwxcvbn'-"),
    Qwerty("qwertyuiopasdfghjkl'zxcvbnm-");

    companion object {
        fun of(lang: Lang) = if (lang == Lang.Fr) Azerty else Qwerty
    }
}

/** The two pages of symbols, in the same 28 places. */
private val Symbols = listOf(
    "1234567890@#&_-+=/\\|.,:;!?'\"",
    "()[]{}<>~^éèêàâçùûîô$€£%*`°§",
)

/** Where a key sits on the grid of ten columns. */
private class Place(val row: Int, val column: Int, val width: Int = 1) {
    val end get() = column + width
}

private const val Columns = 10
private const val Characters = 28
private const val Delete = 28
private const val Turn = 29
private const val ClearOrMore = 30
private const val Space = 31

/** The same 32 places on every page: the characters, then Delete, the page key, Clear (or more symbols) and Space. */
private val Places = List(Characters) { Place(it / Columns, it % Columns) } +
    listOf(Place(2, 8, 2), Place(3, 0, 2), Place(3, 2, 2), Place(3, 4, 6))
private val Rows = Places.indices.groupBy { Places[it].row }.values.toList()

private fun keyAt(row: Int, column: Int): Int? = Places.indexOfFirst { it.row == row && column >= it.column && column < it.end }.takeIf { it >= 0 }

/** Which page the keyboard shows and where the remote is on it (or was, once it left), starting on [first]. */
@Stable
class TvKeyboardState(private val letters: TvLetters = TvLetters.of(I18n.lang), first: Char = letters.keys[0]) {
    /** 0: the letters, then the pages of symbols. */
    internal var page by mutableIntStateOf(0)
    private val keys = List(Places.size) { FocusRequester() }
    private var current = letters.keys.indexOf(first).coerceAtLeast(0)

    /** The column the remote travels in: Space is six wide, so Down then Up comes back to the key it left. */
    private var column = Places[current].column

    /** The key the remote is on, or was on last. */
    val focus: FocusRequester get() = keys[current]

    internal fun character(i: Int) = (if (page == 0) letters.keys else Symbols[page - 1])[i].toString()

    internal fun requester(i: Int) = keys[i]

    internal fun landed(i: Int) {
        current = i
        if (column !in Places[i].column until Places[i].end) column = Places[i].column
    }

    internal fun above(i: Int) = keyAt(Places[i].row - 1, column)?.let(keys::get)
    internal fun below(i: Int) = keyAt(Places[i].row + 1, column)?.let(keys::get)
    internal fun before(i: Int) = keyAt(Places[i].row, Places[i].column - 1)?.let(keys::get)
    internal fun after(i: Int) = keyAt(Places[i].row, Places[i].end)?.let(keys::get)
}

/**
 * The search boards' keyboard: letters, two pages of symbols, Delete, Clear and a wide Space, on a card. Right from its
 * last column goes to [rightOut], or to what's level with the key; Left and Up from its edges leave it too.
 */
@Composable
internal fun TvKeyboard(state: TvKeyboardState, onEdit: ((String) -> String) -> Unit, modifier: Modifier = Modifier, rightOut: () -> FocusRequester? = { null }) {
    Column(
        modifier.clip(RoundedCornerShape(28.bp)).background(Color(0xFF191919)).border(1.bp, Color(0xFF2C2C2C), RoundedCornerShape(28.bp)).padding(14.bp),
        verticalArrangement = Arrangement.spacedBy(4.bp),
    ) {
        for (row in Rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.bp)) {
                for (i in row) {
                    val at = Modifier.focusRequester(state.requester(i)).onFocusChanged { if (it.isFocused) state.landed(i) }.focusProperties {
                        up = state.above(i) ?: FocusRequester.Default
                        // Nothing under the keyboard: Down there would land on a result further down, on the right.
                        down = state.below(i) ?: FocusRequester.Cancel
                        left = state.before(i) ?: FocusRequester.Default
                        right = state.after(i) ?: rightOut() ?: FocusRequester.Default
                    }
                    Key(i, faceOf(i, state, onEdit), at)
                }
            }
        }
    }
}

/** What a key shows ([label] or [icon]), its [name] read aloud, and what it does. */
private class Face(val name: String, val label: String? = null, val icon: IconDef? = null, val press: () -> Unit)

/** Key [i] on the page shown. The key itself stays the same one from page to page, so the remote stays on it. */
private fun faceOf(i: Int, state: TvKeyboardState, onEdit: ((String) -> String) -> Unit): Face {
    val page = state.page
    return when (i) {
        Delete -> Face(t("Delete"), icon = AppIcons.Backspace) { onEdit(::rubbed) }
        Turn -> if (page == 0) Face(t("Numbers and symbols"), "?123") { state.page = 1 } else Face(t("Letters"), "abc") { state.page = 0 }
        ClearOrMore -> if (page == 0) Face(t("Clear"), t("Clear")) { onEdit { "" } } else Face(t("More symbols"), "$page/2") { state.page = 3 - page }
        Space -> Face(t("Space"), icon = AppIcons.SpaceBar) { onEdit { typed(it, " ") } }
        else -> state.character(i).let { c -> Face(c, c) { onEdit { typed(it, c) } } }
    }
}

@Composable
private fun Key(i: Int, face: Face, modifier: Modifier) {
    val special = i >= Characters
    TvPressable(face.press, modifier.semantics { if (face.label != face.name) contentDescription = face.name }) { focused ->
        val ink = if (focused) SeedyColors.InkInverse else SeedyColors.White
        Box(
            Modifier.size((60 * Places[i].width - 4).bp, 76.bp).clip(RoundedCornerShape(16.bp))
                .background(if (focused) SeedyColors.Inverse else if (special) Color(0xFF262626) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            if (face.icon != null) SIcon(face.icon, size = 30.bp, color = ink)
            if (face.label != null) SText(face.label, size = if (special) 21.bsp else 27.bsp, weight = 700, color = ink, maxLines = 1)
        }
    }
}

/** A search never starts with a space. */
private fun typed(text: String, more: String) = (text + more).trimStart(' ')

private fun rubbed(text: String) = text.dropLast(1)

/** A real keyboard types too, wherever the remote is on the page: its characters and Backspace. */
internal fun Modifier.typesWith(onEdit: ((String) -> String) -> Unit): Modifier = onPreviewKeyEvent { e ->
    val edit: (String) -> String = if (e.key == Key.Backspace) ::rubbed else e.character?.let { c -> { text -> typed(text, c) } } ?: return@onPreviewKeyEvent false
    if (e.type == KeyEventType.KeyDown) onEdit(edit)
    true
}

/** What the key writes, in small letters like the keyboard's; null for arrows, Enter, shortcuts and accents waiting for their letter. */
private val KeyEvent.character: String?
    get() {
        val native = nativeKeyEvent
        if (native.isMetaPressed || (native.isCtrlPressed && !native.isAltPressed)) return null
        val code = native.unicodeChar
        if (code == 0 || code and KeyCharacterMap.COMBINING_ACCENT != 0 || Character.isISOControl(code)) return null
        return String(Character.toChars(code)).lowercase()
    }
