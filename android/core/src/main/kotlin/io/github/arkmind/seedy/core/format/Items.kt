package io.github.arkmind.seedy.core.format

import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import java.util.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.LocationType
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.jellyfin.sdk.model.api.UserItemDataDto

/* Item labels, as the web app writes them (web/src/lib/format.ts). */

const val TICKS_PER_SECOND = 10_000_000L

fun ticksToSeconds(ticks: Long?): Double = (ticks ?: 0L) / TICKS_PER_SECOND.toDouble()

/** "52 min", "1 h 05 min". Anything that runs at all is at least "1 min"; "0 min" reads as broken. */
fun duration(seconds: Double): String {
    val totalMin = if (seconds > 0) max(1, (seconds / 60).roundToInt()) else 0
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h == 0) "$m min" else "$h h ${m.toString().padStart(2, '0')} min"
}

val BaseItemDto.runtime: String get() = runTimeTicks?.let { duration(ticksToSeconds(it)) }.orEmpty()

val BaseItemDto.remainingSeconds: Double
    get() = max(0.0, ticksToSeconds(runTimeTicks) - ticksToSeconds(userData?.playbackPositionTicks))

/** "34 min left". */
fun timeLeft(seconds: Double): String = t("{time} left", "time" to duration(seconds))

/** How far into the title this person is, 0–1. */
val BaseItemDto.progress: Float
    get() {
        userData?.playedPercentage?.takeIf { it > 0 }?.let { return min(1.0, it / 100).toFloat() }
        val total = runTimeTicks ?: 0L
        val pos = userData?.playbackPositionTicks ?: 0L
        return if (total > 0) min(1f, pos.toFloat() / total) else 0f
    }

/** "S3 E2", "Special 1", "E4". */
val BaseItemDto.episodeTag: String
    get() {
        val s = parentIndexNumber
        val e = indexNumber ?: return ""
        val end = indexNumberEnd?.let { "–$it" }.orEmpty()
        return when (s) {
            null -> "E$e"
            0 -> t("Special {n}", "n" to "$e$end")
            else -> t("S{s} E{e}", "s" to s, "e" to "$e$end")
        }
    }

/** "S3 · E2", the boards' badge and button form. */
val BaseItemDto.episodeShort: String
    get() {
        val e = indexNumber ?: return ""
        val s = parentIndexNumber ?: return "E$e"
        return if (s == 0) t("Special {n}", "n" to e) else "S$s · E$e"
    }

val BaseItemDto.year: Int? get() = productionYear ?: premiereDate?.year

/** "2024–2026" for a running or finished series, the year for anything else. */
val BaseItemDto.yearRange: String
    get() {
        val start = year ?: return ""
        if (type != BaseItemKind.SERIES) return start.toString()
        val end = endDate?.year
        if (status == "Continuing") {
            val now = LocalDate.now().year
            return if (now > start) "$start–$now" else start.toString()
        }
        return if (end != null && end != start) "$start–$end" else start.toString()
    }

private val ratingCountry = Regex(
    "^(GB|UK|IE|DE|AT|CH|FR|BE|NL|LU|ES|PT|IT|SE|NO|DK|FI|IS|PL|CZ|HU|RO|BG|GR|TR|RU|UA|AU|NZ|BR|MX|AR|CL|CO|JP|KR|CN|HK|TW|IN|SG|ZA|CA|US)-",
)

/** "TV-MA", without a country prefix ("FR-12" → "12"), as on the web. */
val BaseItemDto.rating: String get() = officialRating?.trim()?.replace(ratingCountry, "").orEmpty()

/** Joins the parts that aren't blank: join("2026", "", "Drama") → "2026 · Drama". */
fun join(vararg parts: Any?, separator: String = " · "): String =
    parts.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }.joinToString(separator)

/** "Resume S3 · E2", "Play", "Resume" — the hero's and details' main button. */
fun playLabel(play: BaseItemDto): String {
    val verb = if ((play.userData?.playbackPositionTicks ?: 0L) > 0L) t("Resume") else t("Play")
    if (play.type != BaseItemKind.EPISODE || play.indexNumber == null) return verb
    return "$verb ${play.episodeShort}"
}

/** The hero's line under the title: "2026 · TV-MA · Drama · Thriller · Mystery". */
val BaseItemDto.heroMeta: String
    get() = join(year, rating, *genres.orEmpty().take(3).toTypedArray())

/** A card's title for anything: an episode shows its series' name. */
val BaseItemDto.cardTitle: String get() = (if (type == BaseItemKind.EPISODE) seriesName else null) ?: name.orEmpty()

private fun languageName(code: String?): String? {
    if (code.isNullOrBlank() || code == "und") return null
    val locale = java.util.Locale.forLanguageTag(code)
    val name = locale.getDisplayLanguage(io.github.arkmind.seedy.core.i18n.I18n.locale)
    return name.takeIf { it.isNotBlank() && it != code }?.replaceFirstChar { it.titlecase(io.github.arkmind.seedy.core.i18n.I18n.locale) } ?: code
}

/** A track title that only names its language ("English", "Français", "eng") adds nothing to the label. */
private fun sameLanguage(title: String, code: String?): Boolean {
    if (code.isNullOrBlank()) return false
    val locale = java.util.Locale.forLanguageTag(code)
    val names = listOf(code, locale.getDisplayLanguage(java.util.Locale.ENGLISH), locale.getDisplayLanguage(locale), locale.getDisplayLanguage(io.github.arkmind.seedy.core.i18n.I18n.locale))
    return names.any { it.isNotBlank() && it.equals(title.trim(), ignoreCase = true) }
}

/** An audio track as the player lists it: "English" over "5.1 · Atmos · Original" or "Audio description · 2.0". */
fun audioTrackLabel(s: org.jellyfin.sdk.model.api.MediaStream): Pair<String, String> {
    val language = languageName(s.language)
    val name = language ?: s.title ?: s.displayTitle ?: t("Track {n}", "n" to s.index)
    val extra = s.title?.takeIf {
        language != null && !sameLanguage(it, s.language) && !it.contains(Regex("\\b(5\\.1|7\\.1|2\\.0|stereo|mono)\\b", RegexOption.IGNORE_CASE))
    }
    val spatial = when (s.audioSpatialFormat) {
        org.jellyfin.sdk.model.api.AudioSpatialFormat.DOLBY_ATMOS -> "Atmos"
        org.jellyfin.sdk.model.api.AudioSpatialFormat.DTSX -> "DTS:X"
        else -> null
    }
    return name to join(extra, audioChannels(s.channels), spatial, if (s.isOriginal) t("Original") else null)
}

/** "5.1", "7.1", "2.0", "1.0": how the boards write a track's channels. */
private fun audioChannels(channels: Int?): String? = when (channels) {
    null, 0 -> null
    1 -> "1.0"
    2 -> "2.0"
    6 -> "5.1"
    8 -> "7.1"
    else -> t("{n} channels", "n" to channels)
}

/** A subtitle track: "English (SDH)" over "Default", "Forced" or the track's own title. */
fun subtitleTrackLabel(s: org.jellyfin.sdk.model.api.MediaStream): Pair<String, String> {
    val base = languageName(s.language) ?: s.title ?: s.displayTitle ?: t("Track {n}", "n" to s.index)
    val name = when {
        s.isHearingImpaired -> "$base (SDH)"
        s.isForced -> t("{language} (forced)", "language" to base)
        else -> base
    }
    val title = s.title?.takeIf { languageName(s.language) != null && !it.equals(base, true) && !sameLanguage(it, s.language) }
    return name to join(title, if (s.isDefault) t("Default") else null)
}

/** "1:48", "4:12", "1:02:09": a length or a position in whole seconds. */
fun clockOf(seconds: Double): String {
    val s = max(0, seconds.toInt())
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = (s % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
}

/** "1×", "1.25×": the player's speed. */
fun playbackSpeedLabel(speed: Float): String = (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString().trimEnd('0')) + "×"

/** "IN" for Ines Northey: the first letters of a name's first two words. */
fun nameInitials(name: String): String = name.split(' ').filter { w -> w.any { it.isLetter() } }.take(2).joinToString("") { it.first().uppercase() }

/** "01:48", "1:02:03". */
fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/**
 * An episode's line in lists: "54 min · 25 Sep" once aired, "52 min · 50 min left" when started, "Airs Fri 23 Oct"
 * when it's still to come.
 */
fun episodeMeta(e: BaseItemDto): String {
    val date = e.premiereDate?.toLocalDate()
    if (date != null && date.isAfter(LocalDate.now())) return t("Airs {date}", "date" to weekdayDate(date))
    return join(e.runtime, if (e.inProgress) timeLeft(e.remainingSeconds) else date?.let(::dayMonth))
}

/**
 * An episode's line in a season's list: "54 min · 25 Sep", "52 min · 34 min left", "Airs Fri 23 Oct"; with
 * [showWatched], "54 min · Watched" once it's seen.
 */
fun seasonEpisodeMeta(ep: BaseItemDto, today: LocalDate = LocalDate.now(), showWatched: Boolean = false): String {
    val day = ep.premiereDay
    if (ep.isVirtual) return day?.let { if (it.isAfter(today)) t("Airs {date}", "date" to weekdayDate(it)) else dayMonth(it) }.orEmpty()
    return join(
        ep.runtime,
        when {
            showWatched && ep.userData?.played == true -> t("Watched")
            ep.inProgress -> timeLeft(ep.remainingSeconds)
            else -> day?.let(::dayMonth)
        },
    )
}

/** "3 seasons": a series' ChildCount is its season count. */
val BaseItemDto.seasonsLabel: String
    get() = childCount?.takeIf { it > 0 }?.let { tn(it, "{n} season", "{n} seasons") }.orEmpty()

/** "New": an unwatched episode added to the server in the last 7 days. */
val BaseItemDto.isNewEpisode: Boolean
    get() {
        if (userData?.played == true) return false
        val added = dateCreated ?: return false
        return daysFromToday(added.toLocalDate()) >= -7
    }

/**
 * Started and not finished. A title being watched again is too: Jellyfin keeps it played meanwhile, and only drops the
 * position once it's finished or marked watched.
 */
val BaseItemDto.inProgress: Boolean
    get() = progress > 0f && (userData?.played != true || (userData?.playbackPositionTicks ?: 0L) > 0L)

/** A library card's line under the title, as on the web: the year for films, the years for shows. */
val BaseItemDto.libraryMeta: String
    get() = when (type) {
        BaseItemKind.SERIES -> yearRange
        BaseItemKind.EPISODE -> join(seriesName, episodeTag)
        BaseItemKind.BOX_SET -> childCount?.takeIf { it > 0 }?.let { tn(it, "{n} title", "{n} titles") }.orEmpty()
        BaseItemKind.MUSIC_ALBUM -> join(albumArtist, year)
        else -> year?.toString().orEmpty()
    }

/** The TV grid's longer line: "2026 · 1 h 54 min", "2025 · 1 h 12 min left", "2024–2026 · 3 seasons". */
val BaseItemDto.libraryMetaLong: String
    get() = when (type) {
        BaseItemKind.SERIES -> join(yearRange, seasonsLabel)
        BaseItemKind.MOVIE, BaseItemKind.VIDEO, BaseItemKind.MUSIC_VIDEO -> join(year, if (inProgress) timeLeft(remainingSeconds) else runtime)
        else -> libraryMeta
    }

/** The score shown with a star ("8.4"), or null. */
val BaseItemDto.score: String? get() = communityRating?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f", it) }

/** A TMDB-style score as "★ 7.4", or null without one. */
fun starRating(r: Double?): String? = r?.takeIf { it > 0 }?.let { "★ " + String.format(Locale.US, "%.1f", it) }

/** An episode's number in its season: "2", "2–3". */
val BaseItemDto.episodeNumber: String
    get() = indexNumber?.let { n -> indexNumberEnd?.let { "$n–$it" } ?: "$n" }.orEmpty()

/** Jellyfin's placeholder for an episode or season it knows about but has no file for. */
val BaseItemDto.isVirtual: Boolean get() = locationType == LocationType.VIRTUAL

/** The day a title premiered (Jellyfin's premiere dates are calendar days). */
val BaseItemDto.premiereDay: LocalDate? get() = premiereDate?.toLocalDate()

/** The user data Jellyfin leaves out until this profile touches [item]. */
fun blankUserData(item: BaseItemDto): UserItemDataDto =
    UserItemDataDto(playbackPositionTicks = 0, playCount = 0, isFavorite = false, played = false, key = item.id.toString(), itemId = item.id)

/** The item with its heart set, making its user data when it has none. */
fun BaseItemDto.withFavorite(on: Boolean): BaseItemDto = copy(userData = (userData ?: blankUserData(this)).copy(isFavorite = on))

/** The item with its heart set; an item without user data stays without. */
fun BaseItemDto.favorited(on: Boolean): BaseItemDto = copy(userData = userData?.copy(isFavorite = on))

/** [id]'s heart set in a list (see [favorited]). */
fun List<BaseItemDto>.favorited(id: UUID, on: Boolean): List<BaseItemDto> = map { if (it.id == id) it.favorited(on) else it }
