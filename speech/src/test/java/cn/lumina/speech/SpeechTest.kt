package cn.lumina.speech

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechTest {
    @get:Rule val temp = TemporaryFolder()

    private fun model(data: ByteArray) = Model("test", "test", "test.tzf", 0, data.size,
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) })

    @Test fun modelsAreBoundToLanguageAndFixedRevision() {
        assertEquals(listOf("zh-Hans", "en", "ja"), languages.map { it.code })
        assertEquals(3, languages.distinctBy { it.sha256 }.size)
        for (m in languages) assertTrue(m.url.endsWith("/$REVISION/models/${m.file}.gz"))
    }

    @Test fun rawAndCompressedImportsMatch() {
        val data = ByteArray(78383) { it.toByte() }
        val zipped = ByteArrayOutputStream().also { GZIPOutputStream(it).use { stream -> stream.write(data) } }
        for (source in listOf(data, zipped.toByteArray())) {
            val progress = mutableListOf<Int>()
            val file = model(data).install(temp.root, source.inputStream(), {}) { progress.add(it) }
            assertArrayEquals(data, file.readBytes())
            assertEquals(100, progress.last())
        }
    }

    @Test fun corruptTruncatedOversizedOrCancelledInstallPreservesWorkingCopy() {
        val data = "complete".toByteArray()
        val model = model(data)
        val file = model.install(temp.root, data.inputStream(), {}) {}
        for (invalid in listOf("corrupted", "complet", "COMPLETE")) {
            assertThrows(IllegalArgumentException::class.java) {
                model.install(temp.root, invalid.byteInputStream(), {}) {}
            }
        }
        val job = SpeechJob()
        assertThrows(CancellationException::class.java) {
            model.install(temp.root, data.inputStream(), job::check) { job.cancel() }
        }
        assertArrayEquals(data, file.readBytes())
        assertEquals(listOf(file), temp.root.listFiles()!!.toList())
    }

    private fun pcm16(frames: Int, vararg values: Int): ByteBuffer {
        val bytes = ByteBuffer.allocate(2 * frames * values.size).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { values.forEach { bytes.putShort(it.toShort()) } }
        bytes.rewind()
        return bytes
    }

    @Test fun aacPrimingInterpretedAsMillisecondsDoesNotEraseFirstWords() {
        assertEquals(1024, encoderDelaySamples("audio/mp4a-latm", 48000, 49152))
        assertEquals(1024, encoderDelaySamples("audio/mp4a-latm", 44100, 45158))
        assertEquals(1024, encoderDelaySamples("audio/mp4a-latm", 44100, 45159))
    }

    @Test fun unrelatedDelaysAndCodecsArePreserved() {
        for (delay in listOf(0, 1024, 2112, 4096, 48000, 49151, 49153)) {
            assertEquals(delay, encoderDelaySamples("audio/mp4a-latm", 48000, delay))
        }
        assertEquals(49152, encoderDelaySamples("audio/opus", 48000, 49152))
    }

    @Test fun stereoDownmixPreservesAmplitudeAndDuration() {
        val bytes = ByteArrayOutputStream()
        val converter = Pcm16(bytes)
        converter.write(pcm16(48000, -8192, 4096), 48000, 2, 2, 0)
        converter.finish()
        assertArrayEquals(pcm16(16000, -2048).array(), bytes.toByteArray())
    }

    @Test fun fractionalRateIsInvariantToCodecSplits() {
        val values = pcm16(44100, 8500).array()
        fun convert(chunk: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val pcm = Pcm16(out)
            for (i in values.indices step chunk) {
                val block = ByteBuffer.wrap(values, i, minOf(chunk, values.size - i))
                pcm.write(block, 44100, 1, 2, i * 500000L / 44100)
            }
            pcm.finish()
            assertEquals(16000L, pcm.samples)
            return out.toByteArray()
        }
        assertArrayEquals(convert(200), convert(values.size))
    }

    @Test fun smallRateUpsamplesAndTrackDelayAddsSilence() {
        val out = ByteArrayOutputStream()
        val pcm = Pcm16(out)
        pcm.write(pcm16(2, 529), 8000, 1, 2, 125000)
        pcm.finish()
        assertArrayEquals(ByteArray(4000) + pcm16(4, 529).array(), out.toByteArray())
    }

    @Test fun floatClippingAndInvalidSamples() {
        val out = ByteArrayOutputStream()
        val pcm = Pcm16(out)
        val b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        b.putFloat(-2f).putFloat(Float.NaN).putFloat(1.1f).rewind()
        pcm.write(b, 16000, 1, 4, 0)
        pcm.finish()
        assertArrayEquals(pcm16(1, -32768, 0, 32767).array(), out.toByteArray())
    }

    @Test fun subtitleAndPlainTextRoundTrip() {
        val srt = "1\n00:00:00,120 --> 00:00:02,100\n测试。\n\n2\n00:00:03,500 --> 00:00:05,920\nHello 日本語\n\n"
        val cues = mutableListOf<Cue>()
        readSubtitles(srt.reader().buffered()) { cues.add(it) }
        val full = StringWriter()
        val plain = StringWriter()
        writeSubtitles(full, cues, false)
        writeSubtitles(plain, cues, true)
        assertEquals(srt, full.toString().replace("\r", ""))
        assertEquals("测试。\r\nHello 日本語\r\n", plain.toString())
    }

    @Test fun invalidSubRipCannotBeShownAsCompleted() {
        for (invalid in listOf("2\n", "1\n00:01 --> 00:02\nabc\n\n", "1\n00:00:00,100 --> 00:00:01,220\n")) {
            assertThrows(IllegalArgumentException::class.java) { readSubtitles(invalid.reader().buffered()) {} }
        }
    }
}
