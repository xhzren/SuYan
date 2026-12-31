package cn.lumina.speech

import org.junit.Assert.*
import org.junit.Test

class PreviewTest {
    private val first = Cue("00:00:01,010 --> 00:00:02,035", "日本語")
    private val second = Cue("00:00:02,035 --> 00:00:03,500", "字幕")
    private val cues = listOf(first, second, Cue("00:00:06,120 --> 00:00:07,200", "第三句"))

    @Test fun boundariesGapsAndReverseSeeking() {
        assertEquals(-1, cues.activeCue(1009))
        assertEquals(0, cues.activeCue(1010))
        assertEquals(1, cues.activeCue(2035))
        assertEquals(-1, cues.activeCue(3500))
        assertEquals(2, cues.activeCue(6200))
        assertEquals(-1, cues.activeCue(7200))
        assertEquals(0, cues.activeCue(2034))
    }

    @Test fun followWaitsOnlyForUnprocessedMedia() {
        assertTrue(emptyList<Cue>().waitingForCue(0, true, true))
        assertFalse(cues.waitingForCue(3800, true, true))
        assertTrue(cues.waitingForCue(7200, true, true))
        assertFalse(cues.waitingForCue(7200, true, false))
        assertFalse(cues.waitingForCue(7200, false, true))
        assertFalse(cues.waitingForCue(1000, true, true))
    }

    @Test fun shortJapaneseCueUsesOnlyAvailableGapAndExportsSameInterval() {
        val line = Cue("00:00:03,840 --> 00:00:04,040", "はい")
        val items = mutableListOf(line)
        items.holdShortCueUntil(0)
        assertEquals(line, items.single())
        items.holdShortCueUntil(4200)
        assertEquals(0, items.activeCue(4199))
        assertEquals(-1, items.activeCue(4200))
        items.holdShortCueUntil(36880)
        val out = java.io.StringWriter()
        writeSubtitles(out, items, false)
        assertTrue(out.toString().contains("00:00:03,840 --> 00:00:04,640"))
        assertEquals(4640L, items.single().endMs)
    }

    @Test fun longFileAndGrowingIndex() {
        val live = mutableListOf<Cue>()
        assertEquals(-1, live.activeCue(360000001))
        live.add(Cue("100:00:00,000 --> 100:00:01,000", "字幕"))
        assertEquals(0, live.activeCue(360000001))
    }

    @Test fun malformedOrOverlappingTimestampsFailClosed() {
        for (timing in listOf("00:00:03,000 --> 00:00:02,100", "00:60:00,000 --> 01:01:01,000",
                "00:00:00,000 --> 00:00:00,000")) {
            assertThrows(IllegalArgumentException::class.java) { Cue(timing, "x") }
        }
        val srt = "1\n${first.timing}\nA\n\n2\n${first.timing}\nB\n\n"
        assertThrows(IllegalArgumentException::class.java) { readSubtitles(srt.reader().buffered()) {} }
    }
}
