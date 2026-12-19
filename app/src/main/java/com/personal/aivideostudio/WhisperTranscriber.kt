package com.personal.aivideostudio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.nio.ByteOrder
import kotlin.math.floor

/** Decodes a local audio URI and runs multilingual Whisper entirely on-device. */
object WhisperTranscriber {
    private const val TARGET_SAMPLE_RATE = 16000
    private const val WHISPER_WINDOW_SAMPLES = 29 * TARGET_SAMPLE_RATE
    private const val MAX_AUDIO_SECONDS = 15 * 60

    fun transcribe(context: Context, uri: Uri, language: String): String {
        require(uri.scheme == "content" || uri.scheme == "file") {
            "Select a local audio file from this device."
        }
        check(WhisperModelManager.isReady(context)) {
            "Download the offline Whisper model before transcribing."
        }
        val samples = decodeToMono16k(context, uri)
        require(samples.isNotEmpty()) { "No audio samples could be decoded from this file." }

        val directory = WhisperModelManager.modelDirectory(context)
        val model = OfflineModelConfig(
            whisper = OfflineWhisperModelConfig(
                encoder = File(directory, "tiny-encoder.int8.onnx").absolutePath,
                decoder = File(directory, "tiny-decoder.int8.onnx").absolutePath,
                language = normalizeLanguage(language),
                task = "transcribe",
                tailPaddings = 1000
            ),
            tokens = File(directory, "tiny-tokens.txt").absolutePath,
            numThreads = 2,
            provider = "cpu",
            modelType = "whisper"
        )
        val recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = TARGET_SAMPLE_RATE, featureDim = 80),
                modelConfig = model,
                decodingMethod = "greedy_search"
            )
        )
        try {
            val output = StringBuilder()
            var offset = 0
            while (offset < samples.size) {
                check(!Thread.currentThread().isInterrupted) { "Offline transcription was cancelled." }
                val end = minOf(offset + WHISPER_WINDOW_SAMPLES, samples.size)
                val window = samples.copyOfRange(offset, end)
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(window, TARGET_SAMPLE_RATE)
                    recognizer.decode(stream)
                    val text = recognizer.getResult(stream).text.trim()
                    if (text.isNotBlank()) {
                        if (output.isNotEmpty()) output.append('\n')
                        output.append(text)
                    }
                } finally {
                    stream.release()
                }
                offset = end
            }
            return output.toString().trim()
        } finally {
            recognizer.release()
        }
    }

    private fun normalizeLanguage(language: String): String = when (language.lowercase()) {
        "ur", "ur-pk" -> "ur"
        "hi", "hi-in" -> "hi"
        "ar", "ar-sa" -> "ar"
        "en", "en-us", "en-gb" -> "en"
        else -> "ur"
    }

    private fun decodeToMono16k(context: Context, uri: Uri): FloatArray {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var decoderStarted = false
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var audioFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    audioFormat = format
                    break
                }
            }
            require(audioTrack >= 0 && audioFormat != null) { "The selected file does not contain an audio track." }
            val format = audioFormat
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val sourceRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            require(sourceRate in 8000..192000) { "This audio sample rate is not supported." }
            val declaredDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            require(declaredDurationUs <= MAX_AUDIO_SECONDS * 1_000_000L || declaredDurationUs <= 0L) {
                "For memory safety, offline transcription is limited to 15 minutes per audio file. Split longer audio and transcribe each part."
            }
            extractor.selectTrack(audioTrack)
            if (mime == "audio/raw") {
                return decodeRawAudio(extractor, format, sourceRate)
            }
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()
            decoderStarted = true

            val resampler = StreamingResampler(sourceRate, TARGET_SAMPLE_RATE)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var outputChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            while (!outputDone) {
                check(!Thread.currentThread().isInterrupted) { "Offline transcription was cancelled." }
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(10000)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                            ?: throw IllegalStateException("Audio decoder returned an empty input buffer.")
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex, 0, size, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = decoder.dequeueOutputBuffer(info, 10000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val decodedFormat = decoder.outputFormat
                        outputChannels = decodedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (decodedFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            check(decodedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) == sourceRate) {
                                "The audio decoder changed sample rate unexpectedly."
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                            decodedFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ) {
                            pcmEncoding = decodedFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    else -> if (outputIndex >= 0) {
                        if (info.size > 0) {
                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                                ?: throw IllegalStateException("Audio decoder returned an empty output buffer.")
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)
                            outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                            ) {
                                val frameCount = outputBuffer.remaining() / (4 * outputChannels)
                                repeat(frameCount) {
                                    var mono = 0f
                                    repeat(outputChannels) { mono += outputBuffer.float }
                                    resampler.accept(mono / outputChannels)
                                }
                            } else {
                                val frameCount = outputBuffer.remaining() / (2 * outputChannels)
                                repeat(frameCount) {
                                    var mono = 0f
                                    repeat(outputChannels) {
                                        mono += outputBuffer.short.toFloat() / 32768f
                                    }
                                    resampler.accept(mono / outputChannels)
                                }
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
                check(resampler.outputCount <= MAX_AUDIO_SECONDS * TARGET_SAMPLE_RATE) {
                    "The audio file is longer than the 15-minute offline transcription limit."
                }
            }
            return resampler.toArray()
        } finally {
            if (decoderStarted) {
                try { decoder?.stop() } catch (_: Exception) { }
            }
            try { decoder?.release() } catch (_: Exception) { }
            extractor.release()
        }
    }

    private fun decodeRawAudio(
        extractor: MediaExtractor,
        format: MediaFormat,
        sourceRate: Int
    ): FloatArray {
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
        val encoding = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            format.containsKey(MediaFormat.KEY_PCM_ENCODING)
        ) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        val maxInput = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
        } else 1024 * 1024
        val buffer = java.nio.ByteBuffer.allocate(maxInput).order(ByteOrder.LITTLE_ENDIAN)
        val resampler = StreamingResampler(sourceRate, TARGET_SAMPLE_RATE)
        while (true) {
            check(!Thread.currentThread().isInterrupted) { "Offline transcription was cancelled." }
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            buffer.position(0)
            buffer.limit(size)
            val bytesPerSample = if (
                encoding == AudioFormat.ENCODING_PCM_FLOAT &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
            ) 4 else if (encoding == AudioFormat.ENCODING_PCM_8BIT) 1 else 2
            val frameCount = buffer.remaining() / (bytesPerSample * channels)
            repeat(frameCount) {
                var mono = 0f
                repeat(channels) {
                    val sample = when {
                        encoding == AudioFormat.ENCODING_PCM_FLOAT &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> buffer.float
                        encoding == AudioFormat.ENCODING_PCM_8BIT ->
                            ((buffer.get().toInt() and 0xff) - 128) / 128f
                        else -> buffer.short.toFloat() / 32768f
                    }
                    mono += sample
                }
                resampler.accept(mono / channels)
            }
            extractor.advance()
            check(resampler.outputCount <= MAX_AUDIO_SECONDS * TARGET_SAMPLE_RATE) {
                "The audio file is longer than the 15-minute offline transcription limit."
            }
        }
        return resampler.toArray()
    }

    private class StreamingResampler(
        private val inputRate: Int,
        private val outputRate: Int
    ) {
        private var inputIndex = 0L
        private var nextOutputPosition = 0.0
        private var previous = 0f
        private var hasPrevious = false
        private var output = FloatArray(65536)
        var outputCount = 0
            private set

        fun accept(sample: Float) {
            val currentIndex = inputIndex.toDouble()
            if (!hasPrevious) {
                previous = sample
                hasPrevious = true
                inputIndex++
                return
            }
            val step = inputRate.toDouble() / outputRate.toDouble()
            while (nextOutputPosition <= currentIndex) {
                val fraction = (nextOutputPosition - (currentIndex - 1.0)).coerceIn(0.0, 1.0)
                append((previous + (sample - previous) * fraction.toFloat()).coerceIn(-1f, 1f))
                nextOutputPosition += step
            }
            previous = sample
            inputIndex++
        }

        private fun append(value: Float) {
            if (outputCount >= output.size) output = output.copyOf(output.size * 2)
            output[outputCount++] = value
        }

        fun toArray(): FloatArray = output.copyOf(outputCount)
    }
}
