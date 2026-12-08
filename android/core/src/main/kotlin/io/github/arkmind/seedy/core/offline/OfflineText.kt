package io.github.arkmind.seedy.core.offline

import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.i18n.Lang
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.core.i18n.tn
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

/** Words the download pages share on the phone and the TV. */
object OfflineText {
    /** "4.2 GB", "17 GB", "850 MB" (French: "4,2 Go"). */
    fun size(bytes: Long): String {
        val fr = I18n.lang == Lang.Fr
        val gb = bytes / 1e9
        if (gb >= 1 || bytes <= 0) {
            val n = if (gb >= 10) gb.roundToLong().toString() else "%.1f".format(I18n.locale, gb)
            return n + if (fr) " Go" else " GB"
        }
        return (bytes / 1e6).roundToLong().coerceAtLeast(1).toString() + if (fr) " Mo" else " MB"
    }

    /** "S3 E2". */
    fun code(item: BaseItemDto): String = "S${item.parentIndexNumber ?: 0} E${item.indexNumber ?: 0}"

    /** "Northbound · S3 E3" for an episode, the title for a movie. */
    fun name(item: BaseItemDto): String =
        if (item.type == BaseItemKind.EPISODE && item.seriesName != null) "${item.seriesName} · ${code(item)}" else item.name.orEmpty()

    /** Settings › Download quality's names. */
    fun quality(key: String): String = when (key) {
        "saver" -> t("Data saver")
        "original" -> t("Original")
        else -> t("High")
    }

    /** "Today, 18:42", "Yesterday, 09:10", "3 Dec, 18:42"; "Not yet" for never. */
    fun synced(at: Long): String {
        if (at <= 0) return t("Not yet")
        val zone = ZoneId.systemDefault()
        val then = Instant.ofEpochMilli(at).atZone(zone)
        val time = then.format(DateTimeFormatter.ofPattern("HH:mm", I18n.locale))
        val today = LocalDate.now(zone)
        return when (then.toLocalDate()) {
            today -> t("Today, {time}", "time" to time)
            today.minusDays(1) -> t("Yesterday, {time}", "time" to time)
            else -> t("{date}, {time}", "date" to then.format(DateTimeFormatter.ofPattern("d MMM", I18n.locale)), "time" to time)
        }
    }

    /** "goes in 3 days", "goes today". */
    fun goesIn(at: Long, now: Long = System.currentTimeMillis()): String {
        val days = ((at - now) / 86_400_000.0).let { kotlin.math.ceil(it).toInt() }
        return if (days <= 0) t("goes today") else tn(days, "goes in {n} day", "goes in {n} days")
    }

    /** Settings › Remove what I've watched: "Right away", "After a day", "After a week", "After a month", "Never". */
    fun removeAfter(days: Int): String = when {
        days < 0 -> t("Never")
        days == 0 -> t("Right away")
        days == 1 -> t("After a day")
        days == 7 -> t("After a week")
        days == 30 -> t("After a month")
        else -> tn(days, "After {n} day", "After {n} days")
    }

    /** "The Pass marked watched, your place in The Quiet Engine and 1 watchlist change. Downloads picked up again." */
    fun backOnline(s: OfflineSync.Summary, downloading: Boolean): String {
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
}
