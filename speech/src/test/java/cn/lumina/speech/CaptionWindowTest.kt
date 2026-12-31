package cn.lumina.speech

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class CaptionWindowTest {
    private val spoken = listOf(Cue("00:00:02,000 --> 00:00:03,250", "こんにちは"))

    @Test fun seekTwoHoursSkipsThePrefixAndDropsStaleResultsEvenAfterSeekingBack() {
        val timeline = CaptionTimeline()
        val early = timeline.update(0, 8000000)!!
        val late = timeline.update(7200000, 8000000)!!
        assertEquals(7198000L, late.startMs)
        assertEquals(7214000L, late.endMs)
        assertNull(timeline.text(7200000))
        assertFalse(timeline.complete(early, spoken))
        val again = timeline.update(0, 8000000)!!
        assertFalse(timeline.complete(early, spoken))
        assertFalse(timeline.complete(late, spoken))
        assertTrue(timeline.complete(again, spoken))
        assertEquals("こんにちは", timeline.text(2000))
    }

    @Test fun prefetchIsReusedAcrossBoundaryAndOnlyOnePartAhead() {
        val t = CaptionTimeline()
        val start = t.update(500, 24000)!!
        assertSame(start, t.update(1500, 24000))
        assertTrue(t.complete(start, spoken))
        val next = t.update(3000, 24000)!!
        assertSame(next, t.update(12000, 24000))
        assertTrue(t.complete(next, spoken))
        assertEquals("", t.text(11999))
        assertEquals("こんにちは", t.text(12000))
        assertEquals("", t.text(13250))
        assertNull(t.update(23999, 24000))
        assertNull(t.update(2500, 24000))
        assertEquals("こんにちは", t.text(2500))
    }

    @Test fun silenceIsCachedAndHistoryIsBounded() {
        val t = CaptionTimeline()
        for (i in 0L..6L) {
            val ms = i * PART_MS
            assertTrue(t.complete(t.update(ms, -1)!!, emptyList()))
            assertEquals("", t.text(ms))
            assertNull(t.update(ms, -1))
        }
        assertNull(t.text(0))
        assertEquals("", t.text(12000))
    }

    @Test fun pcmSeekTrimsPrerollAndTailWithoutHoursOfZeroPadding() {
        val out = ByteArrayOutputStream()
        val pcm = Pcm16(out)
        val window = CaptionWindow(600)
        fun packet() = ByteBuffer.allocate(320 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(320) { putShort(it.toShort()); putShort(it.toShort()) }
            rewind()
        }
        pcm.write(packet(), 16000, 2, 2, window.startUs - 40000, window)
        pcm.write(packet(), 16000, 2, 2, window.startUs - 10000, window)
        assertEquals(160L, pcm.samples)
        assertEquals(160, ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).short.toInt())
        pcm.write(packet(), 16000, 2, 2, window.endUs - 10000, window)
        pcm.write(packet(), 16000, 2, 2, window.endUs, window)
        pcm.finish()
        assertEquals(16000 * 16L, pcm.samples)
        assertEquals(159, ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).getShort(out.size()-2).toInt())
    }

    @Test fun pretranslationOnlyReceivesCuesOwnedByTheCurrentAndFollowingPart() {
        val t = CaptionTimeline()
        val padding = Cue("00:00:12,000 --> 00:00:13,000", "padding")
        t.complete(t.update(0, 30000)!!, spoken + padding)
        t.complete(t.update(1000, 30000)!!, listOf(Cue("00:00:00,000 --> 00:00:01,000", "before"),
            Cue("00:00:02,000 --> 00:00:03,000", "next")))
        assertEquals(listOf("こんにちは", "next"), t.upcoming(2000))
        assertEquals(listOf("next"), t.upcoming(3250))
        assertTrue(t.upcoming(13000).isEmpty())
        assertTrue(t.upcoming(7200000).isEmpty())
    }

    @Test fun japaneseFragmentsShareTranslationWithoutChangingTheClockOrJoiningSentences() {
        val t = CaptionTimeline()
        val cues = listOf(
            Cue("00:00:01,520 --> 00:00:04,760", "群島や湖では必ずしもヨット"),
            Cue("00:00:05,000 --> 00:00:06,440", "は必要ありません。"),
            Cue("00:00:06,440 --> 00:00:07,440", "次"),
            Cue("00:00:08,000 --> 00:00:11,000", "最後")
        )
        t.complete(t.update(0, 12000)!!, cues)
        val combined = listOf("群島や湖では必ずしもヨットは必要ありません。", "次", "最後")
        assertEquals(combined, t.upcoming(1520, true))
        assertEquals(combined, t.upcoming(5400, true))
        assertEquals(cues[1].text, t.text(5400))
        assertEquals("", t.text(4800))
        assertEquals(cues.map { it.text }, t.upcoming(1520, false))
        assertEquals(combined.drop(1), t.upcoming(6440, true))
    }
}
