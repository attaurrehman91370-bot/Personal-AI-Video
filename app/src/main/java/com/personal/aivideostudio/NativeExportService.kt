package com.personal.aivideostudio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.StatFs
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.floor

@UnstableApi
class NativeExportService : Service() {
    companion object {
        const val ACTION_START = "com.personal.aivideostudio.export.START"
        const val ACTION_PROGRESS = "com.personal.aivideostudio.export.PROGRESS"
        const val ACTION_STOP = "com.personal.aivideostudio.export.STOP"
        const val ACTION_TIMEOUT = "com.personal.aivideostudio.export.TIMEOUT"
        const val ACTION_COMPLETED = "com.personal.aivideostudio.export.COMPLETED"
        const val ACTION_FAILED = "com.personal.aivideostudio.export.FAILED"
        const val EXTRA_PROJECT_PATH = "project_path"
        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_OUTPUT_PATH = "output_path"

        private const val CHANNEL_ID = "native_video_export"
        private const val NOTIFICATION_ID = 7314
        private const val PREFS = "native_export_state"
        private const val KEY_STATE = "state"
        private const val KEY_OUTPUT = "output"
        private const val KEY_MESSAGE = "message"

        @Volatile private var serviceActive = false

        fun isActive(): Boolean = serviceActive

        fun persistedState(context: android.content.Context): String =
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY_STATE, "idle") ?: "idle"

        fun takeCompletedOutput(context: android.content.Context): File? {
            val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            val state = prefs.getString(KEY_STATE, "idle")
            if (state != "completed" && state != "saving") return null
            val path = prefs.getString(KEY_OUTPUT, "").orEmpty()
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) {
                prefs.edit().putString(KEY_STATE, "missing").putString(KEY_OUTPUT, "").apply()
                return null
            }
            prefs.edit().putString(KEY_STATE, "saving").apply()
            return file
        }

        fun markInterruptedIfNeeded(context: android.content.Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            if (prefs.getString(KEY_STATE, "idle") != "running" || serviceActive) return false
            prefs.edit()
                .putString(KEY_STATE, "interrupted")
                .putString(KEY_OUTPUT, "")
                .putString(KEY_MESSAGE, "Android stopped the export process. Start the export again.")
                .apply()
            return true
        }
    }

    private var transformer: Transformer? = null
    private var outputFile: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private var progressTask: Runnable? = null
    private var currentStartId = 0
    private var exportGeneration = 0

    override fun onCreate() {
        super.onCreate()
        serviceActive = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Video export",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while Vision Craft Studio renders a video."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                cancelCurrentExport("Export cancelled.", "cancelled")
                stopForegroundCompat()
                stopSelf(startId)
            }
            ACTION_START -> {
                if (transformer != null) return START_NOT_STICKY
                currentStartId = startId
                startAsForeground(buildNotification(0))
                persistState("running", "", "")
                try {
                    val projectFile = File(intent.getStringExtra(EXTRA_PROJECT_PATH).orEmpty())
                    ExportProjectFilePolicy.validate(projectFile, cacheDir)
                    val projectJson = projectFile.readText(Charsets.UTF_8)
                    projectFile.delete()
                    startExport(projectJson)
                } catch (error: Exception) {
                    failExport(error.message ?: "Could not read native export project data.")
                }
            }
            else -> {
                if (transformer == null) {
                    stopForegroundCompat()
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    @OptIn(UnstableApi::class)
    private fun startExport(projectJson: String) {
        try {
            val project = JSONObject(projectJson)
            val settings = project.optJSONObject("export") ?: project
            val clips = project.optJSONArray("clips") ?: JSONArray()
            require(clips.length() > 0) { "The timeline has no exportable clips." }

            val width = evenDimension(settings.optInt("width", 1280))
            val height = evenDimension(settings.optInt("height", 720))
            val fps = settings.optInt("fps", 30).coerceIn(24, 60)
            val quality = settings.optString("quality", "high").lowercase()
            val bitrate = exportBitrate(width, height, fps, quality)
            val estimatedBytes = ((timelineDurationMs / 1000.0) * bitrate / 8.0 * 1.35).toLong().coerceAtLeast(1L)
            val requiredBytes = estimatedBytes * 2L
            val availableBytes = StatFs(cacheDir.absolutePath).availableBytes
            require(availableBytes >= requiredBytes) {
                "Low storage: this export needs about ${(requiredBytes / (1024.0 * 1024.0)).toInt()} MB free, but only ${(availableBytes / (1024.0 * 1024.0)).toInt()} MB is available. Free storage or retry at 720p Standard."
            }
            val editedItems = ArrayList<EditedMediaItem>(clips.length())
            val timelineDurationMs = (0 until clips.length()).sumOf { index ->
                val clip = clips.getJSONObject(index)
                val fallbackDurationMs = clip.optLong("durationMs", 5000L).coerceAtLeast(200L)
                val isImage = clip.optString("type", "video") == "image"
                val trimStartMs = clip.optLong("trimStartMs", 0L).coerceAtLeast(0L)
                val trimEndMs = clip.optLong("trimEndMs", 0L)
                val sourceDurationMs = if (!isImage && trimEndMs > trimStartMs) {
                    (trimEndMs - trimStartMs).coerceAtLeast(1L)
                } else fallbackDurationMs
                val requestedSpeed = clip.optDouble("speed", 1.0)
                val speed = if (requestedSpeed.isFinite()) requestedSpeed.coerceIn(0.25, 4.0) else 1.0
                if (isImage) sourceDurationMs else (sourceDurationMs / speed).toLong().coerceAtLeast(1L)
            }
            val audioSequences = ArrayList<EditedMediaItemSequence>()

            for (index in 0 until clips.length()) {
                val clip = clips.getJSONObject(index)
                val uriText = clip.optString("uri", "")
                require(uriText.isNotBlank()) { "Clip ${index + 1} is missing its media URI." }
                val uri = Uri.parse(uriText)
                require(uri.scheme == "content" || uri.scheme == "file" || uri.scheme == "https") {
                    "Clip ${index + 1} has an invalid media URI."
                }
                val isImage = clip.optString("type", "video") == "image"
                val durationMs = clip.optLong("durationMs", 5000L).coerceAtLeast(200L)
                val trimStartMs = clip.optLong("trimStartMs", 0L).coerceAtLeast(0L)
                val trimEndMs = clip.optLong("trimEndMs", 0L)
                val speed = clip.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4.0f)
                val sourceVolume = (clip.optDouble("audioVolume", 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val itemBuilder = androidx.media3.common.MediaItem.Builder().setUri(uri)

                if (isImage) {
                    itemBuilder.setImageDurationMs(durationMs)
                } else if (trimEndMs > trimStartMs) {
                    itemBuilder.setClippingConfiguration(
                        androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(trimStartMs)
                            .setEndPositionMs(trimEndMs)
                            .build()
                    )
                }

                val videoEffects = listOf(
                    Presentation.createForWidthAndHeight(
                        width,
                        height,
                        Presentation.LAYOUT_SCALE_TO_FIT
                    )
                )
                val videoAudioProcessors = if (!isImage && sourceVolume < 0.999f) {
                    listOf(createNativeGainProcessor(sourceVolume, 0f, 0f, durationMs))
                } else emptyList()
                val editedBuilder = EditedMediaItem.Builder(itemBuilder.build())
                    .setFrameRate(fps)
                    .setEffects(Effects(videoAudioProcessors, videoEffects))

                if (!isImage && kotlin.math.abs(speed - 1f) > 0.001f) {
                    val speedProvider = object : SpeedProvider {
                        override fun getSpeed(timeUs: Long): Float = speed
                        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                    }
                    val speedEffects = Effects.createExperimentalSpeedChangingEffect(speedProvider)
                    editedBuilder.setEffects(
                        Effects(
                            listOf(speedEffects.first) + videoAudioProcessors,
                            listOf(speedEffects.second) + videoEffects
                        )
                    )
                }
                editedItems.add(editedBuilder.build())
            }

            val audioTracks = project.optJSONArray("audioTracks") ?: JSONArray()
            for (trackIndex in 0 until audioTracks.length()) {
                val track = audioTracks.getJSONObject(trackIndex)
                val uriText = track.optString("uri", "")
                require(uriText.isNotBlank()) {
                    "Audio track ${trackIndex + 1} is missing its Android media URI."
                }
                val uri = Uri.parse(uriText)
                require(uri.scheme == "content" || uri.scheme == "file" || uri.scheme == "https") {
                    "Audio track ${trackIndex + 1} has an invalid media URI."
                }
                val startMs = (track.optDouble("startSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val trimInMs = (track.optDouble("trimInSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val requestedDurationMs = (track.optDouble("durationSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val sourceDurationMs = readMediaDurationMs(uri)
                require(sourceDurationMs > trimInMs) {
                    "Audio track ${trackIndex + 1} source trim-in is at or beyond the end of the file."
                }
                val availableSourceMs = sourceDurationMs - trimInMs
                val timelineRemainingMs = (timelineDurationMs - startMs).coerceAtLeast(0L)
                val requestedOrSourceMs = if (requestedDurationMs > 0L) {
                    minOf(requestedDurationMs, availableSourceMs)
                } else availableSourceMs
                val durationMs = minOf(requestedOrSourceMs, timelineRemainingMs)
                require(durationMs >= 200L) {
                    "Audio track ${trackIndex + 1} has no usable duration inside the video timeline."
                }
                val volume = (track.optDouble("volume", 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val fadeInMs = (track.optDouble("fadeInSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val fadeOutMs = (track.optDouble("fadeOutSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val audioItem = androidx.media3.common.MediaItem.Builder()
                    .setUri(uri)
                    .setClippingConfiguration(
                        androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(trimInMs)
                            .setEndPositionMs(trimInMs + durationMs)
                            .build()
                    )
                    .build()
                val editedAudio = EditedMediaItem.Builder(audioItem)
                    .setEffects(
                        Effects(
                            listOf(createNativeGainProcessor(
                                volume,
                                fadeInMs / 1000f,
                                fadeOutMs / 1000f,
                                durationMs
                            )),
                            emptyList()
                        )
                    )
                    .build()
                val sequenceBuilder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                if (startMs > 0L) sequenceBuilder.addGap(startMs * 1000L)
                sequenceBuilder.addItem(editedAudio)
                audioSequences.add(sequenceBuilder.build())
            }

            val sequences = arrayListOf(EditedMediaItemSequence.withAudioAndVideoFrom(editedItems))
            sequences.addAll(audioSequences)
            val composition = Composition.Builder(sequences).build()
            val output = File.createTempFile("vision-craft-export-", ".mp4", cacheDir)
            outputFile = output

            val exportId = ++exportGeneration
            val activeTransformer = Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(this)
                        .setRequestedVideoEncoderSettings(
                            VideoEncoderSettings.Builder().setBitrate(bitrate).build()
                        )
                        .build()
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (exportId != exportGeneration) return
                        exportGeneration++
                        progressTask?.let { handler.removeCallbacks(it) }
                        progressTask = null
                        transformer = null
                        outputFile = null
                        persistState("completed", output.absolutePath, "Native MP4 export finished. Choose where to save it.")
                        sendEvent(ACTION_COMPLETED, 100, "Native MP4 export finished. Choose where to save it.", output.absolutePath)
                        stopForegroundCompat()
                        stopSelf(currentStartId)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        if (exportId != exportGeneration) return
                        val detail = exportException.message ?: "Native export failed."
                        val codecFailure = detail.contains("codec", true) || detail.contains("encoder", true) || detail.contains("format", true)
                        failExport(if (codecFailure) "This device could not use the selected video codec or format. Retry using 720p H.264 Standard." else detail)
                    }
                })
                .build()

            transformer = activeTransformer
            val progress = object : Runnable {
                override fun run() {
                    if (exportId != exportGeneration) return
                    val runningTransformer = transformer ?: return
                    val holder = androidx.media3.transformer.ProgressHolder()
                    if (runningTransformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val value = holder.progress.coerceIn(0, 99)
                        updateNotification(value)
                        sendEvent(ACTION_PROGRESS, value, "Native hardware-accelerated export")
                    }
                    handler.postDelayed(this, 500)
                }
            }
            progressTask = progress
            handler.post(progress)
            activeTransformer.start(composition, output.absolutePath)
        } catch (error: OutOfMemoryError) {
            failExport("The device ran out of memory while preparing export. Retry using 720p H.264 Standard.")
        } catch (error: Exception) {
            val detail = error.message ?: "Could not start native export."
            val codecFailure = detail.contains("codec", true) || detail.contains("encoder", true) || detail.contains("format", true)
            failExport(if (codecFailure) "This device could not use the selected video codec or format. Retry using 720p H.264 Standard." else detail)
        }
    }

    @OptIn(UnstableApi::class)
    private fun createNativeGainProcessor(
        baseGain: Float,
        fadeInSeconds: Float,
        fadeOutSeconds: Float,
        durationMs: Long
    ): GainProcessor {
        val safeGain = baseGain.coerceIn(0f, 1f)
        val fadeIn = fadeInSeconds.coerceAtLeast(0f)
        val fadeOut = fadeOutSeconds.coerceAtLeast(0f)
        val totalDuration = durationMs.coerceAtLeast(0L) / 1000f
        return GainProcessor(object : GainProcessor.GainProvider {
            override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int): Float {
                if (sampleRate <= 0) return safeGain
                val seconds = samplePosition.toFloat() / sampleRate.toFloat()
                val inGain = if (fadeIn > 0f) (seconds / fadeIn).coerceIn(0f, 1f) else 1f
                val remaining = totalDuration - seconds
                val outGain = if (fadeOut > 0f) (remaining / fadeOut).coerceIn(0f, 1f) else 1f
                return safeGain * minOf(inGain, outGain)
            }

            override fun isUnityUntil(samplePosition: Long, sampleRate: Int): Long {
                if (sampleRate <= 0 || safeGain < 1f) return C.TIME_UNSET
                val seconds = samplePosition.toDouble() / sampleRate.toDouble()
                val unityStart = fadeIn.toDouble()
                val unityEnd = if (fadeOut > 0f) totalDuration.toDouble() - fadeOut.toDouble() else Double.POSITIVE_INFINITY
                if (seconds < unityStart || seconds > unityEnd) return C.TIME_UNSET
                if (fadeOut <= 0f) return C.TIME_END_OF_SOURCE
                return (floor(unityEnd * sampleRate).toLong() + 1L)
                    .coerceAtLeast(samplePosition + 1L)
            }
        })
    }

    private fun readMediaDurationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "http" || uri.scheme == "https") {
                retriever.setDataSource(uri.toString(), emptyMap())
            } else {
                retriever.setDataSource(this, uri)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
        } finally {
            retriever.release()
        }
    }

    private fun evenDimension(value: Int): Int = (value.coerceAtLeast(2) / 2) * 2

    private fun exportBitrate(width: Int, height: Int, fps: Int, quality: String): Int {
        val pixels = width.toLong() * height.toLong()
        val base = when {
            pixels >= 3840L * 2160L -> if (fps >= 60) 32_000_000 else 20_000_000
            pixels >= 1920L * 1080L -> if (fps >= 60) 16_000_000 else 10_000_000
            pixels >= 1280L * 720L -> if (fps >= 60) 8_000_000 else 5_000_000
            else -> if (fps >= 60) 5_000_000 else 3_000_000
        }
        val multiplier = when (quality) {
            "standard" -> 0.8
            "maximum" -> 1.2
            else -> 1.0
        }
        return (base * multiplier).toInt().coerceIn(2_000_000, 40_000_000)
    }

    private fun failExport(message: String) {
        exportGeneration++
        progressTask?.let { handler.removeCallbacks(it) }
        progressTask = null
        try { transformer?.cancel() } catch (_: Exception) { }
        transformer = null
        outputFile?.let { if (it.exists()) it.delete() }
        outputFile = null
        persistState("failed", "", message)
        sendEvent(ACTION_FAILED, 0, message)
        stopForegroundCompat()
        stopSelf(currentStartId)
    }

    private fun cancelCurrentExport(message: String, state: String, notify: Boolean = true) {
        exportGeneration++
        progressTask?.let { handler.removeCallbacks(it) }
        progressTask = null
        try { transformer?.cancel() } catch (_: Exception) { }
        transformer = null
        outputFile?.let { if (it.exists()) it.delete() }
        outputFile = null
        persistState(state, "", message)
        if (notify) sendEvent(ACTION_FAILED, 0, message)
    }

    private fun persistState(state: String, output: String, message: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_STATE, state)
            .putString(KEY_OUTPUT, output)
            .putString(KEY_MESSAGE, message)
            .apply()
    }

    private fun sendEvent(action: String, progress: Int, message: String, outputPath: String = "") {
        sendBroadcast(
            Intent(action)
                .setPackage(packageName)
                .putExtra(EXTRA_PROGRESS, progress.coerceIn(0, 100))
                .putExtra(EXTRA_MESSAGE, message)
                .putExtra(EXTRA_OUTPUT_PATH, outputPath)
        )
    }

    private fun updateNotification(progress: Int) {
        val notification = buildNotification(progress)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelCurrentExport(
            "Android stopped the export because its background processing time limit was reached.",
            "timeout",
            notify = false
        )
        sendEvent(ACTION_TIMEOUT, 0, "Android stopped the export because its background processing time limit was reached.")
        stopForegroundCompat()
        stopSelf(startId)
    }

    private fun startAsForeground(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= 35 -> startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
            else -> startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(progress: Int): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Exporting video")
            .setContentText(if (progress > 0) "Rendering video: $progress%" else "Preparing video export")
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onDestroy() {
        progressTask?.let { handler.removeCallbacks(it) }
        progressTask = null
        if (transformer != null) {
            exportGeneration++
            try { transformer?.cancel() } catch (_: Exception) { }
            transformer = null
            outputFile?.let { if (it.exists()) it.delete() }
            outputFile = null
            val message = "Export was interrupted. Start the export again."
            persistState("interrupted", "", message)
            sendEvent(ACTION_FAILED, 0, message)
        }
        serviceActive = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
