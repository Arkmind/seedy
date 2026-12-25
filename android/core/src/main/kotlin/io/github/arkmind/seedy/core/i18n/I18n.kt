package io.github.arkmind.seedy.core.i18n

import android.content.Context
import android.icu.text.PluralRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Seedy's languages, as on the web: English text is the key, wrapped in [t]. French comes from
 * assets/i18n/fr.web.json (the web app's dictionaries, copied by `make android-shared`) and fr.<area>.json (text
 * only the apps have, one file per area). The language is the profile's display.language ("Auto" follows the device); this device remembers the
 * last one so the first screen is already right. Changing it recreates the activity, so [t] may be called anywhere
 * at composition time.
 */
enum class Lang(val code: String) { En("en"), Fr("fr") }

object I18n {
    /** A language with its dictionary: they change together, whichever thread read them. */
    private class Words(val lang: Lang, val dict: Map<String, String>)

    @Volatile
    private var words = Words(Lang.En, emptyMap())

    val lang: Lang get() = words.lang

    private val _changes = MutableStateFlow(lang)

    /** [lang] as it changes, for what outlives the activity and keeps texts or titles in it (its dictionary is in by then). */
    val changes: StateFlow<Lang> = _changes.asStateFlow()

    /** The locale for number and date formatting. English keeps the boards' day-first style. */
    val locale: Locale get() = if (lang == Lang.Fr) Locale.FRANCE else Locale.UK

    fun deviceLang(): Lang = if (Locale.getDefault().language == "fr") Lang.Fr else Lang.En

    /** A stored preference ("auto", "fr", "fr-FR", "en-US"…) → the language Seedy shows. */
    fun resolve(pref: String?): Lang {
        val v = pref?.lowercase().orEmpty()
        return when {
            v.startsWith("fr") -> Lang.Fr
            v.startsWith("en") -> Lang.En
            else -> deviceLang()
        }
    }

    /** Switches to [lang], reading its dictionary first (French has over 5,000 texts: off the main thread at launch). */
    fun load(context: Context, lang: Lang) {
        if (words.lang == lang) return
        words = Words(lang, if (lang == Lang.En) emptyMap() else read(context, lang))
        _changes.value = lang
    }

    private fun read(context: Context, lang: Lang): Map<String, String> = buildMap {
        // The web app's dictionary first, then the apps' own (one file per area: fr.home.json, fr.player.json…).
        val own = context.assets.list("i18n").orEmpty().filter { it.startsWith("${lang.code}.") && it.endsWith(".json") && it != "${lang.code}.web.json" }.sorted()
        for (name in listOf("${lang.code}.web.json") + own) {
            val text = runCatching { context.assets.open("i18n/$name").bufferedReader().use { it.readText() } }.getOrNull()
            if (text != null) putAll(Json.decodeFromString<Map<String, String>>(text))
        }
    }

    internal fun lookup(text: String): String = words.dict[text] ?: text
}

private val placeholder = Regex("""\{(\w+)\}""")

private fun fill(text: String, vars: Array<out Pair<String, Any?>>): String =
    if (vars.isEmpty()) text
    else placeholder.replace(text) { m -> vars.firstOrNull { it.first == m.groupValues[1] }?.second?.toString() ?: m.value }

/** Translate English text. Placeholders like {n} or {name} are filled from [vars] (in both languages). */
fun t(text: String, vararg vars: Pair<String, Any?>): String = fill(I18n.lookup(text), vars)

/** Plural forms: tn(3, "{n} movie", "{n} movies"). The language's own rule picks one (French treats 0 and 1 as singular); an "n" in [vars] writes the number differently ("Nine"). */
fun tn(n: Int, one: String, other: String, vararg vars: Pair<String, Any?>): String {
    val form = runCatching { PluralRules.forLocale(I18n.locale).select(n.toDouble()) }.getOrElse { if (n == 1) "one" else "other" }
    return t(if (form == "one") one else other, *vars, "n" to formatNumber(n))
}

/** Plural forms for a number that may have decimals: tn(4.2, "{n} day", "{n} days") → "4.2 days". */
fun tn(n: Double, one: String, other: String, vararg vars: Pair<String, Any?>): String {
    val form = runCatching { PluralRules.forLocale(I18n.locale).select(n) }.getOrElse { if (n == 1.0) "one" else "other" }
    return t(if (form == "one") one else other, *vars, "n" to formatNumber(n))
}

/** A word whose translation depends on where it stands ("Series|tab" is plural in French); [text] when there's none. */
fun tc(text: String, context: String): String {
    val key = "$text|$context"
    val out = t(key)
    return if (out == key) text else out
}

/** One per language: making a NumberFormat costs far more than using it, and lists format numbers on every row. */
private val numberFormats = ConcurrentHashMap<Locale, NumberFormat>()

fun formatNumber(n: Number): String {
    val locale = I18n.locale
    val format = numberFormats.getOrPut(locale) { NumberFormat.getInstance(locale) }
    // A NumberFormat keeps its working state inside: one thread at a time.
    return synchronized(format) { format.format(n) }
}
