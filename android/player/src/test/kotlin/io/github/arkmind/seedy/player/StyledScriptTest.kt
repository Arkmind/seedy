package io.github.arkmind.seedy.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StyledScriptTest {
    private val script = """
        |[Script Info]
        |ScriptType: v4.00+
        |PlayResX: 1920
        |PlayResY: 1080
        |
        |[V4+ Styles]
        |Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
        |Style: Default,Verdana,55.5,&H00FFFFFF,&H000000FF,&H00282828,&H00000000,-1,0,0,0,100,100,0,0,1,3.75,0,2,65,65,79,1
        |Style: Sign,Arial,50,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,0,0,5,0,0,0,1
        |Style: OP-R,Footlight MT Light,53,&H00FFFFFF,&H00F1C472,&H006E6E6E,&H00000000,-1,0,0,0,100,100,0,0,1,2.5,0,8,25,25,25,1
        |Style: OP -Trad,Footlight MT Light,53,&H00FFFFFF,&H00F1C472,&H006E6E6E,&H00000000,-1,0,0,0,100,100,0,0,1,2.5,0,2,25,25,35,1
        |
        |[Events]
        |Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        |Dialogue: 10,0:01:58.47,0:02:01.03,Default,Lügner,0,0,0,,Un génie, comme je les hais.
        |Dialogue: 0,0:02:01.03,0:02:04.01,Sign,9volt,0,0,0,,{\an7\pos(0,0)\c&H000000&\p1}m -2 -2 l 1922 -2 1922 1082 -2 1082
        |Dialogue: 3,0:02:01.03,0:02:04.01,Sign,9volt,0,0,0,,{\an6\pos(1682,900)\fnHiroshige}Épisode 9 : Aura la Guillotine
        |Dialogue: 6,0:00:31.94,0:00:34.32,OP-R,,0,0,0,fx,{\an5\pos(702.49,51.5)\t(95,95,\1c&HF1C472&)}yu
        |Dialogue: 1,0:00:38.77,0:00:41.18,OP -Trad,,0,0,0,,{\fad(250,250)\blur0.75}Le flux impitoyable du temps s'écoule,
        |Dialogue: 0,0:00:10.00,0:00:12.00,Default,,0,0,0,,{\an8}A line at the top
        |Dialogue: 0,0:00:12.00,0:00:14.00,Sign,,0,0,0,,{\an2}A sign style moved to the bottom
        |Dialogue: 0,0:00:14.00,0:00:16.00,Default,,0,0,0,Banner;10,Scrolling across
        |Dialogue: 0,0:00:16.00,0:00:18.00,Default,,0,0,0,,{\clip(0,0,960,1080)}Half a line
        |Dialogue: 0,0:00:18.00,0:00:20.00,*Default,,0,0,0,,Star style
        |Dialogue: 0,0:00:20.00,0:00:22.00,Nobody,,0,0,0,,Unknown style draws as Default
        |Comment: 0,0:00:22.00,0:00:24.00,Default,,0,0,0,,A comment
        |
        |[Aegisub Project Garbage]
        |Video File: ep09.mkv
    """.trimMargin()

    /** The text of each Dialogue line (ten columns, the text last). */
    private fun events(part: String) = part.lines().filter { it.startsWith("Dialogue:") }.map { it.substringAfter(':').split(',', limit = 10).last() }

    @Test
    fun dialogueAtTheBottomGoesApart() {
        val (dialogue, rest) = StyledScript.split(script)
        assertEquals(
            listOf(
                "Un génie, comme je les hais.",
                "{\\fad(250,250)\\blur0.75}Le flux impitoyable du temps s'écoule,",
                "{\\an2}A sign style moved to the bottom",
                "Star style",
                "Unknown style draws as Default",
            ),
            events(dialogue),
        )
        assertEquals(6, events(rest).size)
    }

    @Test
    fun bothPartsKeepTheHeader() {
        val (dialogue, rest) = StyledScript.split(script)
        for (part in listOf(dialogue, rest)) {
            assertTrue(part.contains("PlayResY: 1080"))
            assertTrue(part.contains("Style: OP -Trad,"))
            assertTrue(part.contains("[Aegisub Project Garbage]"))
            assertTrue(part.contains("[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"))
            assertTrue(!part.contains("Comment:"))
        }
    }

    @Test
    fun aPartWithoutALineIsLeftOut() {
        val both = StyledScript.of(script, emptyList())
        assertNotNull(both.dialogue)
        assertNotNull(both.rest)
        // Dialogue alone (most shows), signs alone, and nothing at all.
        val lines = script.lines()
        val plain = StyledScript.of(lines.filterNot { it.startsWith("Dialogue:") && "Un génie" !in it }.joinToString("\n"), emptyList())
        assertNotNull(plain.dialogue)
        assertNull(plain.rest)
        val signs = StyledScript.of(lines.filterNot { it.startsWith("Dialogue:") && "Épisode 9" !in it }.joinToString("\n"), emptyList())
        assertNull(signs.dialogue)
        assertNotNull(signs.rest)
        val none = StyledScript.of(lines.filterNot { it.startsWith("Dialogue:") }.joinToString("\n"), emptyList())
        assertNull(none.dialogue)
        assertNull(none.rest)
    }

    @Test
    fun subtitlesMoveWithTheVideosFrames() {
        val fps = 24000f / 1001
        // Every millisecond of a second draws at one of its 24 frames, in order.
        val drawn = (0L until 1_000L).map { videoFrameMs(it, fps) }
        assertEquals(24, drawn.distinct().size)
        assertEquals(drawn.sorted(), drawn)
        // A frame's own start, rounded to the millisecond as files do, is that frame.
        for (n in listOf(0, 1, 2, 3, 1_000, 100_000)) {
            val start = Math.round(n * 1000.0 / fps)
            assertEquals(start, videoFrameMs(start, fps))
        }
        // The rate isn't known: as before.
        assertEquals(1_234L, videoFrameMs(1_234, 0f))
    }

    @Test
    fun oldSsaStylesToo() {
        val ssa = """
            |[Script Info]
            |ScriptType: v4.00
            |
            |[V4 Styles]
            |Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, TertiaryColour, BackColour, Bold, Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, AlphaLevel, Encoding
            |Style: Default,Arial,20,16777215,65535,65535,0,0,0,1,2,2,2,10,10,10,0,0
            |Style: Top,Arial,20,16777215,65535,65535,0,0,0,1,2,2,6,10,10,10,0,0
            |
            |[Events]
            |Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            |Dialogue: Marked=0,0:00:01.00,0:00:02.00,Default,,0000,0000,0000,,Bottom
            |Dialogue: Marked=0,0:00:02.00,0:00:03.00,Top,,0000,0000,0000,,Top
            |Dialogue: Marked=0,0:00:03.00,0:00:04.00,Top,,0000,0000,0000,,{\a2}Moved down
        """.trimMargin()
        val (dialogue, rest) = StyledScript.split(ssa)
        assertEquals(listOf("Bottom", "{\\a2}Moved down"), events(dialogue))
        assertEquals(listOf("Top"), events(rest))
    }
}
