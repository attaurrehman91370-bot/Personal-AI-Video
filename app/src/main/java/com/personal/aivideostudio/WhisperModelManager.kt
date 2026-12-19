package com.personal.aivideostudio

import android.content.Context
import android.os.StatFs
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads the official multilingual Sherpa-ONNX Whisper tiny model.
 * Only the int8 encoder, int8 decoder and tokenizer are extracted.
 * The model stays in app-private storage and works offline after download.
 */
object WhisperModelManager {
    private const val MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2"
    private const val MIN_ARCHIVE_BYTES = 80L * 1024L * 1024L
    private const val MIN_ENCODER_BYTES = 1L * 1024L * 1024L
    private const val MIN_DECODER_BYTES = 10L * 1024L * 1024L
    private const val MIN_TOKENS_BYTES = 100L * 1024L

    interface Listener {
        fun onProgress(percent: Int, message: String)
        fun onComplete(success: Boolean, message: String)
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)
    @Volatile private var activeConnection: HttpURLConnection? = null
    @Volatile private var downloading = false

    fun modelDirectory(context: Context): File =
        File(context.filesDir, "whisper-tiny")

    fun isReady(context: Context): Boolean {
        val dir = modelDirectory(context)
        return File(dir, "tiny-encoder.int8.onnx").length() >= MIN_ENCODER_BYTES &&
            File(dir, "tiny-decoder.int8.onnx").length() >= MIN_DECODER_BYTES &&
            File(dir, "tiny-tokens.txt").length() >= MIN_TOKENS_BYTES
    }

    @Synchronized
    fun download(context: Context, listener: Listener): Boolean {
        if (downloading) return false
        downloading = true
        cancelled.set(false)
        val appContext = context.applicationContext
        executor.execute {
            val archive = File(appContext.cacheDir, "whisper-tiny.tar.bz2.part")
            val staging = File(appContext.filesDir, "whisper-tiny.installing")
            try {
                archive.delete()
                staging.deleteRecursively()
                val existingModelBytes = modelDirectory(appContext).walkTopDown()
                    .filter { it.isFile }
                    .sumOf { it.length() }
                val requiredFreeBytes = 240L * 1024L * 1024L + existingModelBytes
                val availableBytes = StatFs(appContext.filesDir.absolutePath).availableBytes
                check(availableBytes >= requiredFreeBytes) {
                    "Free at least ${formatBytes(requiredFreeBytes)} of internal storage before downloading Whisper."
                }
                listener.onProgress(0, "Downloading multilingual Whisper model (about 116 MB).")
                val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                }
                activeConnection = connection
                connection.connect()
                check(connection.responseCode in 200..299) {
                    "Model download failed with HTTP ${connection.responseCode}."
                }
                val expected = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                var received = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(archive).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            check(!cancelled.get()) { "Model download cancelled." }
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            received += count
                            val percent = if (expected > 0L) {
                                (received * 85L / expected).toInt().coerceIn(1, 85)
                            } else {
                                1
                            }
                            listener.onProgress(percent, "Downloading Whisper model: ${formatBytes(received)}.")
                        }
                        output.fd.sync()
                    }
                }
                activeConnection = null
                connection.disconnect()
                check(archive.length() >= MIN_ARCHIVE_BYTES) {
                    "Downloaded model archive is incomplete (${formatBytes(archive.length())})."
                }
                check(!cancelled.get()) { "Model download cancelled." }

                check(staging.mkdirs()) { "Could not create model installation folder." }
                val extracted = HashSet<String>()
                FileInputStreamCompat.open(archive).use { fileInput ->
                    BZip2CompressorInputStream(BufferedInputStream(fileInput), true).use { bzip ->
                        TarArchiveInputStream(bzip).use { tar ->
                            while (true) {
                                check(!cancelled.get()) { "Model installation cancelled." }
                                val entry = tar.nextTarEntry ?: break
                                if (!entry.isFile) continue
                                val name = entry.name.substringAfterLast('/')
                                if (name !in setOf(
                                        "tiny-encoder.int8.onnx",
                                        "tiny-decoder.int8.onnx",
                                        "tiny-tokens.txt"
                                    )
                                ) continue
                                val target = File(staging, name)
                                FileOutputStream(target).use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val count = tar.read(buffer)
                                        if (count < 0) break
                                        output.write(buffer, 0, count)
                                    }
                                    output.fd.sync()
                                }
                                extracted.add(name)
                                listener.onProgress(
                                    85 + extracted.size * 4,
                                    "Installing Whisper model files (${extracted.size}/3)."
                                )
                            }
                        }
                    }
                }
                check(extracted.size == 3) { "Whisper archive did not contain all required model files." }
                check(File(staging, "tiny-encoder.int8.onnx").length() >= MIN_ENCODER_BYTES)
                check(File(staging, "tiny-decoder.int8.onnx").length() >= MIN_DECODER_BYTES)
                check(File(staging, "tiny-tokens.txt").length() >= MIN_TOKENS_BYTES)
                check(!cancelled.get()) { "Model installation cancelled." }

                val destination = modelDirectory(appContext)
                val backup = File(appContext.filesDir, "whisper-tiny.previous")
                backup.deleteRecursively()
                if (destination.exists()) {
                    check(destination.renameTo(backup)) { "Could not replace the previous Whisper model." }
                }
                if (!staging.renameTo(destination)) {
                    if (backup.exists()) backup.renameTo(destination)
                    error("Could not finish installing the Whisper model.")
                }
                backup.deleteRecursively()
                archive.delete()
                listener.onProgress(100, "Whisper model is installed and ready for offline use.")
                listener.onComplete(true, "Multilingual Whisper model installed. Transcription can now run offline.")
            } catch (error: Exception) {
                archive.delete()
                staging.deleteRecursively()
                listener.onComplete(false, error.message ?: "Whisper model download failed.")
            } finally {
                activeConnection?.disconnect()
                activeConnection = null
                downloading = false
            }
        }
        return true
    }

    fun cancel() {
        cancelled.set(true)
        activeConnection?.disconnect()
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}

/** Small wrapper to keep the model manager's file opening explicit. */
private object FileInputStreamCompat {
    fun open(file: File) = file.inputStream()
}
