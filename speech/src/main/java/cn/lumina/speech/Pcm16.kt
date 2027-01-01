package cn.lumina.speech

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Mix, integrate and resample with integer phase across codec buffer boundaries. */
internal class Pcm16(private val output: OutputStream) {
    private var rate = 0
    private var phase = 0
    private var area = 0.0
    var samples = 0L
        private set

    private fun emit(value: Int) {
        val v = value.coerceIn(-32768, 32767)
        output.write(v and 255)
        output.write((v shr 8) and 255)
        samples++
    }

    fun write(pcm: ByteBuffer, hz: Int, channels: Int, encoding: Int, ptsUs: Long,
              window: CaptionWindow? = null) {
        require(hz in 8000..384000 && channels in 1..32)
        if (rate != hz) {
            phase = 0
            area = 0.0
            rate = hz
        }
        pcm.order(ByteOrder.LITTLE_ENDIAN)
        val width = when (encoding) {
            2 -> 2 // ENCODING_PCM_16BIT
            3 -> 1 // unsigned 8 bit
            4, 22 -> 4 // float or signed 32 bit
            21 -> 3 // packed 24 bit
            else -> error("unsupported PCM")
        }
        require(pcm.remaining() % (width * channels) == 0)
        val relativeUs = if (window == null) ptsUs else {
            val stride = width * channels
            val range = window.cut(ptsUs, hz, pcm.remaining() / stride)
            if (range.isEmpty()) return
            val base = pcm.position()
            pcm.limit(base + (range.last + 1) * stride)
            pcm.position(base + range.first * stride)
            ptsUs + range.first * 1_000_000L / hz - window.startUs
        }
        // Tolerate codec rounding. Preserve a late track start or a gap in the media timeline.
        val lag = relativeUs.coerceAtLeast(0) / 1000 * 16 - samples
        if (lag > 1280) {
            require(lag <= 16000L * 600)
            repeat(lag.toInt()) { emit(0) }
        }
        // Stereo recordings with inverted polarity can cancel speech completely.
        // Only fall back to one channel when the entire decoded block nearly nulls.
        val useLeft = channels == 2 && encoding == 2 && cancelsInMono(pcm)
        while (pcm.hasRemaining()) {
            var mono = 0.0
            if (useLeft) {
                mono = pcm.short.toDouble() * 2
                pcm.short
            } else repeat(channels) {
                mono += when (encoding) {
                    2 -> pcm.short.toDouble()
                    3 -> ((pcm.get().toInt() and 255) - 128) * 256.0
                    4 -> pcm.float.let { if (it.isFinite()) it.coerceIn(-1f, 1f) * 32768.0 else 0.0 }
                    21 -> { pcm.get(); pcm.short.toDouble() }
                    else -> (pcm.int shr 16).toDouble()
                }
            }
            mono /= channels
            var span = 16000
            while (span > 0) {
                val step = minOf(span, rate - phase)
                area += mono * step
                span -= step
                phase += step
                if (phase == rate) {
                    emit((area / rate).roundToInt())
                    phase = 0
                    area = 0.0
                }
            }
        }
    }

    private fun cancelsInMono(data: ByteBuffer): Boolean {
        if (data.remaining() < 4 * 32) return false
        var original = 0L
        var sum = 0L
        for (i in data.position() until data.limit() step 4) {
            val left = data.getShort(i).toLong()
            val right = data.getShort(i + 2).toLong()
            original += left * left + right * right
            sum += (left + right) * (left + right)
        }
        return sum < original / 100
    }

    fun finish() {
        if (phase > 0) emit((area / phase).roundToInt())
        phase = 0
        area = 0.0
        output.flush()
    }
}

// Some MP4 extractors (observed on API 28) interpret AAC's 1024 priming samples
// as 1024 milliseconds. Passing that through to MediaCodec drops the first second.
internal fun encoderDelaySamples(mime: String, rate: Int, delay: Int): Int {
    if (mime != "audio/mp4a-latm" || rate !in 8000..384000) return delay
    val scaled = rate * 1024
    return if (delay in scaled / 1000..(scaled + 999) / 1000) 1024 else delay
}
