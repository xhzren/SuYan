package cn.lumina.speech

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    private val interview = Cue("00:00:09,440 --> 00:00:11,000", "这并不是告别。")

    @Test fun selectedAudioOverridesDefaultAndAmbiguousListsPreferDefault() {
        assertEquals(1, CaptionAudio(1, 2).resolve(listOf(true, false)))
        assertEquals(1, CaptionAudio(-1, 0).resolve(listOf(false, true)))
        assertEquals(1, CaptionAudio(0, 1).resolve(listOf(false, true)))
        assertEquals(0, CaptionAudio(1, 2).resolve(listOf(false)))
        assertEquals(-1, CaptionAudio(0, 1).resolve(emptyList()))
    }

    @Test fun enablingAtOneMinuteEightShowsEarlyResultWithoutWaitingForEof() {
        val timeline = CaptionTimeline()
        val window = timeline.update(68000, 732000)!!
        assertEquals(58000L, window.startMs)
        timeline.preview(window, interview)
        assertEquals(interview.text, timeline.text(68000))
        assertNull(timeline.text(69000))
        assertNull(timeline.info(68000))
        assertTrue(timeline.complete(window, listOf(interview), 1))
        assertEquals(interview.text, timeline.text(68000))
        assertEquals("", timeline.text(69000))
        assertEquals(CaptionInfo(2, 1, 67440L), timeline.info(65000))
    }

    @Test fun oldPreviewCannotCrossSeekOrHideSilence() {
        val timeline = CaptionTimeline()
        val window = timeline.update(68000, 732000)!!
        timeline.preview(window, interview)
        timeline.update(125000, 732000)
        val again = timeline.update(68000, 732000)!!
        timeline.preview(window, interview)
        assertNull(timeline.text(68000))
        timeline.complete(again, listOf(Cue("00:00:00,000 --> 00:00:01,500", "前一段")))
        assertEquals(CaptionInfo(1, 0, null), timeline.info(68000))
        assertEquals("", timeline.text(68000))
    }

    @Test fun paddingBridgesLatePrefetchOnlyWhileCueIsActive() {
        val timeline = CaptionTimeline()
        val first = timeline.update(11000, 30000)!!
        timeline.complete(first, listOf(Cue("00:00:11,600 --> 00:00:12,750", "跨界")))
        val next = timeline.update(12000, 30000)!!
        assertEquals("跨界", timeline.text(12100))
        assertNull(timeline.text(12750))
        timeline.complete(next, emptyList())
        assertEquals("", timeline.text(12100))
    }

    @Test fun invertedStereoDoesNotDecodeAsSilence() {
        val data = ByteBuffer.allocate(4 * 4800).order(ByteOrder.LITTLE_ENDIAN)
        repeat(4800) { data.putShort(12000).putShort(-12000) }
        data.flip()
        val out = ByteArrayOutputStream()
        val pcm = Pcm16(out)
        pcm.write(data, 48000, 2, 2, 58000000, CaptionWindow(5))
        pcm.finish()
        assertEquals(1600L, pcm.samples)
        assertEquals(12000, ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).short.toInt())
    }
}
