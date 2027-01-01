package cn.lumina.speech

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.io.OutputStream

/** Decode one audio track only. No dependency on the app's player or its video pipeline. */
internal fun decodeAudio(context: Context, source: Uri, output: OutputStream,
                         job: SpeechJob, progress: (Long, Long) -> Unit, window: CaptionWindow? = null,
                         audio: CaptionAudio? = null): Int {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, source, null)
        val tracks = (0 until extractor.trackCount).filter {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        if (tracks.isEmpty()) throw SpeechFailure("没有找到可读取的音轨")
        val ordinal = audio?.resolve(tracks.map {
            val format = extractor.getTrackFormat(it)
            format.containsKey(MediaFormat.KEY_IS_DEFAULT) && format.getInteger(MediaFormat.KEY_IS_DEFAULT) == 1
        }) ?: 0
        val track = tracks[ordinal]
        val input = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        val duration = if (input.containsKey(MediaFormat.KEY_DURATION)) input.getLong(MediaFormat.KEY_DURATION) else 0L
        val mime = requireNotNull(input.getString(MediaFormat.KEY_MIME))
        if (input.containsKey(MediaFormat.KEY_ENCODER_DELAY) && input.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            val delay = input.getInteger(MediaFormat.KEY_ENCODER_DELAY)
            val corrected = encoderDelaySamples(mime, input.getInteger(MediaFormat.KEY_SAMPLE_RATE), delay)
            if (delay != corrected) input.setInteger(MediaFormat.KEY_ENCODER_DELAY, corrected)
        }
        if (window != null && window.startUs > 0L) {
            extractor.seekTo(window.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            // Priming applies to the beginning of the track only.
            if (extractor.sampleTime > 0) input.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
        }
        val codec = MediaCodec.createDecoderByType(mime)
        val pcm = Pcm16(output)
        try {
            codec.configure(input, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var format = input
            var sentEnd = false
            var lastActivity = SystemClock.elapsedRealtime()
            var nextUpdate = 0L
            while (true) {
                job.check()
                if (!sentEnd) {
                    val i = codec.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val buf = requireNotNull(codec.getInputBuffer(i))
                        buf.clear()
                        val size = if (window != null && extractor.sampleTime >= window.endUs) -1
                            else extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sentEnd = true
                        } else {
                            if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0)
                                throw SpeechFailure("不支持加密音轨")
                            codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        lastActivity = SystemClock.elapsedRealtime()
                    }
                }
                val i = codec.dequeueOutputBuffer(info, 10000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
                if (i >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val data = requireNotNull(codec.getOutputBuffer(i))
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            pcm.write(data, format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), encoding, info.presentationTimeUs, window)
                            if (pcm.samples >= nextUpdate) {
                                progress(pcm.samples / 16, duration / 1000)
                                nextUpdate = pcm.samples + 16000
                            }
                        }
                    } finally {
                        codec.releaseOutputBuffer(i, false)
                    }
                    lastActivity = SystemClock.elapsedRealtime()
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                if (SystemClock.elapsedRealtime() - lastActivity > 30000)
                    throw SpeechFailure("音轨解码超时，请换用其他文件")
            }
            pcm.finish()
            if (pcm.samples == 0L && window == null) throw SpeechFailure("音轨中没有可解码的数据")
            return ordinal
        } finally {
            codec.release()
        }
    } finally {
        extractor.release()
    }
}
