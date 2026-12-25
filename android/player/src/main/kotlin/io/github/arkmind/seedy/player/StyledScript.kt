package io.github.arkmind.seedy.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * A styled subtitle (ASS or SSA) for libass to draw as the file has it ([StyledSubtitles]): the script in two parts
 * and the fonts packed in the file. [dialogue] holds the lines placed at the bottom by their margins, which rise above
 * the player's controls while they show; [rest] the others (signs, karaoke, top lines), which stay where they are.
 * A part without a line is null: it needs no renderer of its own.
 */
class StyledScript(val dialogue: ByteArray?, val rest: ByteArray?, val fonts: List<Font>) {
    class Font(val name: String, val data: ByteArray)

    companion object {
        /** The script at [url] (the server's Stream.ass) and the fonts at [fontUrls] (name to address). */
        suspend fun load(url: String, fontUrls: List<Pair<String, String>>): StyledScript = withContext(Dispatchers.IO) {
            // Two fonts at a time, alongside the script: a fansub can pack dozens of fonts, some of them large.
            val gate = Semaphore(2)
            val (text, fonts) = coroutineScope {
                val script = async { download(url).toString(Charsets.UTF_8) }
                val fonts = fontUrls.map { (name, u) -> async { gate.withPermit { runCatching { Font(name, download(u)) }.getOrNull() } } }
                script.await() to fonts.awaitAll().filterNotNull()
            }
            of(text, fonts)
        }

        /** A script and fonts saved with a download ([fonts]: name to file); a font that can't be read is left out. */
        suspend fun read(file: java.io.File, fonts: List<Pair<String, java.io.File>>): StyledScript = withContext(Dispatchers.IO) {
            of(file.readText(), fonts.mapNotNull { (name, f) -> runCatching { Font(name, f.readBytes()) }.getOrNull() })
        }

        /** [script] in its two parts, the ones without a line left out. */
        internal fun of(script: String, fonts: List<Font>): StyledScript {
            val (dialogue, rest) = split(script)
            return StyledScript(dialogue.takeIf(::hasLines)?.toByteArray(), rest.takeIf(::hasLines)?.toByteArray(), fonts)
        }

        /** Whether a part [split] made has something to draw (its [Events] come last, their format line first). */
        private fun hasLines(part: String) = LINE.find(part, part.lastIndexOf("[Events]\n").coerceAtLeast(0)) != null

        /**
         * The script as two scripts with the same header: the dialogue libass places at the bottom by its margins, and
         * everything else. A line is such dialogue when it's bottom-aligned (its style, or its first `\an`/`\a`: every
         * numbering puts the bottom row at 1–3), has no `\pos`, `\move`, clip or drawing, and isn't a Banner or Scroll.
         */
        fun split(script: String): Pair<String, String> {
            val head = StringBuilder()
            val dialogue = StringBuilder()
            val rest = StringBuilder()
            var section = ""
            var styleFormat: List<String> = emptyList()
            var eventFormat: List<String> = DEFAULT_EVENT_FORMAT
            var eventFormatLine = "Format: " + DEFAULT_EVENT_FORMAT.joinToString(", ")
            val alignments = HashMap<String, Int>()
            for (line in script.removePrefix("\uFEFF").lineSequence()) {
                val t = line.trim()
                if (t.startsWith("[") && t.endsWith("]")) {
                    section = t.lowercase()
                    if (section != "[events]") head.append(line).append('\n')
                    continue
                }
                if (section == "[events]") {
                    when {
                        t.startsWith("Format:", ignoreCase = true) -> {
                            eventFormat = columns(t)
                            eventFormatLine = t
                        }
                        t.startsWith("Dialogue:", ignoreCase = true) ->
                            (if (isDialogue(t, eventFormat, alignments)) dialogue else rest).append(line).append('\n')
                    }
                    continue
                }
                head.append(line).append('\n')
                if (section.endsWith("styles]")) {
                    if (t.startsWith("Format:", ignoreCase = true)) {
                        styleFormat = columns(t)
                    } else if (t.startsWith("Style:", ignoreCase = true) && styleFormat.isNotEmpty()) {
                        val f = fields(t, styleFormat.size)
                        val name = f.getOrNull(styleFormat.indexOf("name"))?.trim()?.trimStart('*')
                        val align = f.getOrNull(styleFormat.indexOf("alignment"))?.trim()?.toIntOrNull()
                        if (name != null && align != null) alignments[name] = align
                    }
                }
            }
            val events = "[Events]\n$eventFormatLine\n"
            return Pair("$head$events$dialogue", "$head$events$rest")
        }

        private val DEFAULT_EVENT_FORMAT = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
        private val LINE = Regex("""^\s*Dialogue:""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
        private val SIGN = Regex("""\\(?:pos|move|i?clip)\s*\(|\\p[1-9]""")
        private val ALIGN = Regex("""\\an?(\d{1,2})(?!\d)""")
        private val TAGS = Regex("""\{([^}]*)\}""")

        private fun isDialogue(line: String, format: List<String>, alignments: Map<String, Int>): Boolean {
            val f = fields(line, format.size)
            val effect = f.getOrNull(format.indexOf("effect"))?.trim().orEmpty()
            if (effect.startsWith("banner", ignoreCase = true) || effect.startsWith("scroll", ignoreCase = true)) return false
            val text = f.getOrNull(format.indexOf("text")).orEmpty()
            val tags = TAGS.findAll(text).joinToString("") { it.groupValues[1] }
            if (SIGN.containsMatchIn(tags)) return false
            val style = f.getOrNull(format.indexOf("style"))?.trim()?.trimStart('*').orEmpty()
            // libass draws a line whose style it doesn't know in Default's.
            val align = ALIGN.find(tags)?.groupValues?.get(1)?.toIntOrNull() ?: alignments[style] ?: alignments["Default"] ?: 2
            return align in 1..3
        }

        /** "Format: Name, Fontname, …" → ["name", "fontname", …]. */
        private fun columns(line: String): List<String> = line.substringAfter(':').split(',').map { it.trim().lowercase() }

        /** A Style or Dialogue line's values; the last one (the text) keeps its commas. */
        private fun fields(line: String, count: Int): List<String> = line.substringAfter(':').split(',', limit = count)

        private fun download(url: String): ByteArray = (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 15_000
            readTimeout = 30_000
            try {
                if (responseCode !in 200..299) throw java.io.IOException("HTTP $responseCode")
                inputStream.use { it.readBytes() }
            } finally {
                disconnect()
            }
        }
    }
}
