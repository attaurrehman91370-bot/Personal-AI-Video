package com.personal.aivideostudio

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.provider.OpenableColumns
import android.os.Bundle
import android.os.Build
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.FrameLayout
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.Player
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Effects
import androidx.media3.exoplayer.ExoPlayer
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var nativePlayerView: PlayerView
    private var nativePlayer: ExoPlayer? = null
    private var nativePreviewUri: String? = null
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var stream: OutputStream? = null
    private var nativeTransformer: Transformer? = null
    private var nativeExportFile: File? = null
    private var pendingNativeExportFile: File? = null
    private val nativeExportBusy = AtomicBoolean(false)
    private val whisperExecutor = Executors.newSingleThreadExecutor()
    private val nativeMediaUriByName = HashMap<String, String>()
    private var nativeExportSessionId = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var nativeProgressTask: Runnable? = null
    private var nativeExportTimeoutReceiverRegistered = false
    private val nativeExportTimeoutReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action == NativeExportService.ACTION_TIMEOUT) handleNativeExportTimeout()
        }
    }
    private var pendingWebPermission: PermissionRequest? = null
    private val saveReq = 4102
    private val openReq = 4103
    private val galleryReq = 4105
    private val audioReq = 4106
    private val microphoneReq = 4104

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(
            this,
            nativeExportTimeoutReceiver,
            IntentFilter(NativeExportService.ACTION_TIMEOUT),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        nativeExportTimeoutReceiverRegistered = true
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backDispatchPending) return
                if (!::web.isInitialized || isFinishing || isDestroyed) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    return
                }
                backDispatchPending = true
                web.evaluateJavascript(
                    "(function(){try{return !!(window.personalStudioHandleBack && window.personalStudioHandleBack())}catch(e){return false}})()"
                ) { handled ->
                    backDispatchPending = false
                    if (!isFinishing && !isDestroyed && handled != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
        root = FrameLayout(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        web = WebView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
        }
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): android.webkit.WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)
        }
        web.addJavascriptInterface(SaveBridge(), "AndroidSave")
        web.addJavascriptInterface(NativeMediaBridge(), "AndroidMedia")
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                chooser?.onReceiveValue(null)
                chooser = cb
                return try {
                    val acceptedTypes = p.acceptTypes.orEmpty()
                        .flatMap { it.split(",") }
                        .map { it.trim().lowercase() }
                        .filter { it.isNotBlank() }
                    val visualMedia = acceptedTypes.any { it.startsWith("image/") || it.startsWith("video/") }
                    val audioOnly = acceptedTypes.isNotEmpty() && acceptedTypes.all { it.startsWith("audio/") }
                    if (visualMedia) {
                        val i = Intent(this@MainActivity, GalleryActivity::class.java)
                        startActivityForResult(i, galleryReq)
                    } else if (audioOnly) {
                        // Force Android's document picker to filter for audio files only.
                        // A generic */* intent can show unrelated Downloads entries and app packages.
                        val audioMimeTypes = arrayOf(
                            "audio/mpeg", "audio/mp4", "audio/aac", "audio/wav", "audio/x-wav",
                            "audio/ogg", "audio/flac", "audio/webm", "audio/3gpp", "audio/amr",
                            "audio/midi", "audio/x-m4a"
                        )
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "audio/*"
                            putExtra(Intent.EXTRA_MIME_TYPES, audioMimeTypes)
                            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivityForResult(i, audioReq)
                    } else {
                        val requestedType = acceptedTypes.firstOrNull() ?: "*/*"
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = requestedType
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivityForResult(i, openReq)
                    }
                    true
                } catch (e: Exception) {
                    chooser = null
                    cb.onReceiveValue(null)
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val wantsAudio = request.resources?.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) == true
                    if (!wantsAudio) {
                        request.deny()
                        return@runOnUiThread
                    }
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        pendingWebPermission?.deny()
                        pendingWebPermission = request
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), microphoneReq)
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingWebPermission == request) pendingWebPermission = null
            }
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        nativePlayerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
        }
        root.addView(nativePlayerView, FrameLayout.LayoutParams(0, 0))
        setContentView(root)
        // Always start at the clean dashboard. Do not restore a stale WebView import/editor page after process recreation.
        web.clearHistory()
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    private fun dp(value: Double): Int = (value * resources.displayMetrics.density).toInt().coerceAtLeast(0)

    private fun ensureNativePlayer(): ExoPlayer {
        val existing = nativePlayer
        if (existing != null) return existing
        return ExoPlayer.Builder(this).build().also { player ->
            nativePlayer = player
            nativePlayerView.player = player
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        web.post { web.evaluateJavascript("window.__nativePlaybackEnded && window.__nativePlaybackEnded();", null) }
                    }
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    val message = JSONObject.quote(error.errorCodeName + ": " + (error.message ?: "Unsupported or damaged video"))
                    web.post { web.evaluateJavascript("window.__nativePlaybackError && window.__nativePlaybackError($message);", null) }
                }
            })
        }
    }

    private fun showNativePreview(uriText: String, x: Double, y: Double, width: Double, height: Double) {
        if (!uriText.startsWith("content://") || width <= 0 || height <= 0) return
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val player = ensureNativePlayer()
            if (nativePreviewUri != uriText) {
                nativePreviewUri = uriText
                player.setMediaItem(MediaItem.fromUri(Uri.parse(uriText)))
                player.prepare()
            }
            val params = FrameLayout.LayoutParams(dp(width), dp(height)).apply {
                leftMargin = dp(x)
                topMargin = dp(y)
                gravity = Gravity.TOP or Gravity.START
            }
            nativePlayerView.layoutParams = params
            nativePlayerView.visibility = View.VISIBLE
            nativePlayerView.bringToFront()
        }
    }

    private fun hideNativePreview() {
        runOnUiThread {
            nativePlayer?.pause()
            nativePlayerView.visibility = View.GONE
        }
    }

    inner class NativeMediaBridge {
        @JavascriptInterface
        fun analyzeImage(uriText: String, requestId: String) {
            fun deliver(payload: String) {
                val id = JSONObject.quote(requestId)
                val data = JSONObject.quote(payload)
                web.post {
                    if (!isFinishing && !isDestroyed) {
                        web.evaluateJavascript(
                            "window.__onNativeImageLabels && window.__onNativeImageLabels($id, $data);",
                            null
                        )
                    }
                }
            }

            val uri = try {
                Uri.parse(uriText).also {
                    require(it.scheme == "content" || it.scheme == "file") {
                        "Image source is not a local Android media URI."
                    }
                }
            } catch (error: Exception) {
                deliver(JSONObject().put("error", error.message ?: "Invalid image URI").toString())
                return
            }

            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            try {
                val image = InputImage.fromFilePath(this@MainActivity, uri)
                labeler.process(image)
                    .addOnSuccessListener { labels ->
                        val result = JSONArray()
                        labels.sortedByDescending { it.confidence }.take(8).forEach { label ->
                            result.put(
                                JSONObject()
                                    .put("text", label.text)
                                    .put("confidence", label.confidence.toDouble())
                            )
                        }
                        deliver(JSONObject().put("labels", result).toString())
                        labeler.close()
                    }
                    .addOnFailureListener { error ->
                        deliver(JSONObject().put("error", error.message ?: "On-device image labeling failed").toString())
                        labeler.close()
                    }
            } catch (error: Exception) {
                deliver(JSONObject().put("error", error.message ?: "Could not read the selected image").toString())
                labeler.close()
            }
        }

        @JavascriptInterface
        fun startNativeExport(projectJson: String): Boolean {
            if (!nativeExportBusy.compareAndSet(false, true)) return false
            runOnUiThread { beginNativeExport(projectJson) }
            return true
        }

        @JavascriptInterface
        fun cancelNativeExport() {
            runOnUiThread {
                nativeExportSessionId++
                nativeProgressTask?.let { mainHandler.removeCallbacks(it) }
                nativeProgressTask = null
                val transformer = nativeTransformer
                nativeTransformer = null
                try {
                    transformer?.cancel()
                } catch (_: Exception) {
                }
                nativeExportBusy.set(false)
                stopNativeExportService()
                nativeExportFile?.let { if (it.exists()) it.delete() }
                nativeExportFile = null
                web.evaluateJavascript(
                    "window.__nativeExportFinished && window.__nativeExportFinished(false, 'Export cancelled.');",
                    null
                )
            }
        }

        @JavascriptInterface
        fun isWhisperModelReady(): Boolean = WhisperModelManager.isReady(this@MainActivity)

        @JavascriptInterface
        fun downloadWhisperModel(): Boolean {
            return WhisperModelManager.download(this@MainActivity, object : WhisperModelManager.Listener {
                override fun onProgress(percent: Int, message: String) {
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed && ::web.isInitialized) {
                            val safeMessage = JSONObject.quote(message)
                            web.evaluateJavascript(
                                "window.__onWhisperModelProgress && window.__onWhisperModelProgress($percent, $safeMessage);",
                                null
                            )
                        }
                    }
                }

                override fun onComplete(success: Boolean, message: String) {
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed && ::web.isInitialized) {
                            val safeMessage = JSONObject.quote(message)
                            web.evaluateJavascript(
                                "window.__onWhisperModelComplete && window.__onWhisperModelComplete($success, $safeMessage);",
                                null
                            )
                        }
                    }
                }
            })
        }

        @JavascriptInterface
        fun cancelWhisperModelDownload() {
            WhisperModelManager.cancel()
        whisperExecutor.shutdownNow()
        }

        @JavascriptInterface
        fun transcribeUploadedAudio(fileName: String, language: String, requestId: String): Boolean {
            val uriText = synchronized(nativeMediaUriByName) { nativeMediaUriByName[fileName] }
            fun deliver(payload: JSONObject) {
                val id = JSONObject.quote(requestId)
                val data = JSONObject.quote(payload.toString())
                mainHandler.post {
                    if (!isFinishing && !isDestroyed && ::web.isInitialized) {
                        web.evaluateJavascript(
                            "window.__onWhisperTranscription && window.__onWhisperTranscription($id, $data);",
                            null
                        )
                    }
                }
            }
            if (uriText.isNullOrBlank()) {
                deliver(JSONObject().put("error", "Re-import the voiceover from Android's audio picker before offline transcription."))
                return false
            }
            if (!WhisperModelManager.isReady(this@MainActivity)) {
                deliver(JSONObject().put("error", "Download the offline Whisper model first."))
                return false
            }
            val uri = try { Uri.parse(uriText) } catch (_: Exception) {
                deliver(JSONObject().put("error", "The selected audio URI is invalid."))
                return false
            }
            whisperExecutor.execute {
                try {
                    val transcript = WhisperTranscriber.transcribe(
                        this@MainActivity.applicationContext,
                        uri,
                        language
                    )
                    if (transcript.isBlank()) {
                        deliver(JSONObject().put("error", "Whisper did not detect speech in this audio."))
                    } else {
                        deliver(JSONObject().put("text", transcript))
                    }
                } catch (error: Exception) {
                    deliver(JSONObject().put("error", error.message ?: "Offline Whisper transcription failed."))
                }
            }
            return true
        }

        @JavascriptInterface
        fun showPlayer(uri: String, x: Double, y: Double, width: Double, height: Double) {
            showNativePreview(uri, x, y, width, height)
        }

        @JavascriptInterface
        fun positionPlayer(x: Double, y: Double, width: Double, height: Double) {
            runOnUiThread {
                if (nativePlayerView.visibility != View.VISIBLE || width <= 0 || height <= 0) return@runOnUiThread
                nativePlayerView.layoutParams = FrameLayout.LayoutParams(dp(width), dp(height)).apply {
                    leftMargin = dp(x)
                    topMargin = dp(y)
                    gravity = Gravity.TOP or Gravity.START
                }
            }
        }

        @JavascriptInterface
        fun hidePlayer() = hideNativePreview()

        @JavascriptInterface
        fun play() { runOnUiThread { nativePlayer?.let { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0); it.play() } } }

        @JavascriptInterface
        fun pause() { runOnUiThread { nativePlayer?.pause() } }

        @JavascriptInterface
        fun seekTo(positionMs: Long) { runOnUiThread { nativePlayer?.seekTo(positionMs.coerceAtLeast(0)) } }
        @JavascriptInterface
        fun duration(): Long = nativePlayer?.duration?.takeIf { it != androidx.media3.common.C.TIME_UNSET } ?: 0L
        @JavascriptInterface
        fun currentPosition(): Long = nativePlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
    }

    @OptIn(UnstableApi::class)
    private fun beginNativeExport(projectJson: String) {
        val exportSessionId = ++nativeExportSessionId
        if (isFinishing || isDestroyed) {
            nativeExportBusy.set(false)
            return
        }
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
            val editedItems = ArrayList<EditedMediaItem>(clips.length())
            val timelineDurationMs = (0 until clips.length()).sumOf { i ->
                val clip = clips.getJSONObject(i)
                val fallbackDurationMs = clip.optLong("durationMs", 5000L).coerceAtLeast(200L)
                val isImage = clip.optString("type", "video") == "image"
                val trimStartMs = clip.optLong("trimStartMs", 0L).coerceAtLeast(0L)
                val trimEndMs = clip.optLong("trimEndMs", 0L)
                val sourceDurationMs = if (!isImage && trimEndMs > trimStartMs) {
                    (trimEndMs - trimStartMs).coerceAtLeast(1L)
                } else {
                    fallbackDurationMs
                }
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
                val itemBuilder = MediaItem.Builder().setUri(uri)

                if (isImage) {
                    itemBuilder.setImageDurationMs(durationMs)
                } else if (trimEndMs > trimStartMs) {
                    itemBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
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
                require(uriText.isNotBlank()) { "Audio track ${trackIndex + 1} is missing its Android media URI." }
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
                } else {
                    availableSourceMs
                }
                val durationMs = minOf(requestedOrSourceMs, timelineRemainingMs)
                require(durationMs >= 200L) {
                    "Audio track ${trackIndex + 1} has no usable duration inside the video timeline."
                }
                val volume = (track.optDouble("volume", 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val fadeInMs = (track.optDouble("fadeInSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val fadeOutMs = (track.optDouble("fadeOutSeconds", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val audioItem = MediaItem.Builder()
                    .setUri(uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(trimInMs)
                            .setEndPositionMs(trimInMs + durationMs)
                            .build()
                    )
                    .build()
                val editedAudio = EditedMediaItem.Builder(audioItem)
                    .setEffects(Effects(listOf(createNativeGainProcessor(volume, fadeInMs / 1000f, fadeOutMs / 1000f, durationMs)), emptyList()))
                    .build()
                val sequenceBuilder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                if (startMs > 0L) sequenceBuilder.addGap(startMs * 1000L)
                sequenceBuilder.addItem(editedAudio)
                audioSequences.add(sequenceBuilder.build())
            }

            val sequences = arrayListOf(EditedMediaItemSequence.withAudioAndVideoFrom(editedItems))
            sequences.addAll(audioSequences)
            val composition = Composition.Builder(sequences).build()
            // Keep each completed export isolated while Android's Save As dialog is open.
            // A fixed cache filename lets a second export overwrite the first pending save.
            val output = File.createTempFile("vision-craft-export-", ".mp4", cacheDir)
            nativeExportFile = output

            val transformer = Transformer.Builder(this)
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
                        if (exportSessionId != nativeExportSessionId) return
                        nativeProgressTask?.let { mainHandler.removeCallbacks(it) }
                        nativeProgressTask = null
                        nativeTransformer = null
                        // Keep the export lock until Save As completes or is cancelled.
                        stopNativeExportService()
                        web.post {
                            web.evaluateJavascript(
                                "window.__nativeExportFinished && window.__nativeExportFinished(true, 'Native MP4 export finished. Choose where to save it.');",
                                null
                            )
                        }
                        promptSaveNativeExport(output)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        if (exportSessionId != nativeExportSessionId) return
                        nativeProgressTask?.let { mainHandler.removeCallbacks(it) }
                        nativeProgressTask = null
                        nativeTransformer = null
                        nativeExportBusy.set(false)
                        stopNativeExportService()
                        nativeExportFile?.let { if (it.exists()) it.delete() }
                        nativeExportFile = null
                        val message = JSONObject.quote(
                            exportException.message ?: "Native export failed."
                        )
                        web.post {
                            web.evaluateJavascript(
                                "window.__nativeExportFinished && window.__nativeExportFinished(false, $message);",
                                null
                            )
                        }
                    }
                })
                .build()

            nativeTransformer = transformer
            startNativeExportService()
            web.evaluateJavascript(
                "window.__nativeExportProgress && window.__nativeExportProgress(1, 'Preparing native export');",
                null
            )
            val progress = object : Runnable {
                override fun run() {
                    if (nativeTransformer !== transformer || !nativeExportBusy.get()) return
                    val holder = androidx.media3.transformer.ProgressHolder()
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val value = holder.progress.coerceIn(0, 99)
                        updateNativeExportService(value)
                        web.evaluateJavascript(
                            "window.__nativeExportProgress && window.__nativeExportProgress($value, 'Native hardware-accelerated export');",
                            null
                        )
                    }
                    mainHandler.postDelayed(this, 500)
                }
            }
            nativeProgressTask = progress
            mainHandler.post(progress)
            transformer.start(composition, output.absolutePath)
        } catch (error: Exception) {
            nativeProgressTask?.let { mainHandler.removeCallbacks(it) }
            nativeProgressTask = null
            nativeExportBusy.set(false)
            nativeTransformer = null
            stopNativeExportService()
            nativeExportFile?.let { if (it.exists()) it.delete() }
            nativeExportFile = null
            val message = JSONObject.quote(error.message ?: "Could not start native export.")
            web.evaluateJavascript(
                "window.__nativeExportFinished && window.__nativeExportFinished(false, $message);",
                null
            )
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
                return (kotlin.math.floor(unityEnd * sampleRate).toLong() + 1L)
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

    private fun evenDimension(value: Int): Int =
        (value.coerceAtLeast(2) / 2) * 2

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

    private fun startNativeExportService() {
        val intent = Intent(this, NativeExportService::class.java).apply {
            action = NativeExportService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun updateNativeExportService(progress: Int) {
        val intent = Intent(this, NativeExportService::class.java).apply {
            action = NativeExportService.ACTION_PROGRESS
            putExtra(NativeExportService.EXTRA_PROGRESS, progress.coerceIn(0, 100))
        }
        startService(intent)
    }

    private fun stopNativeExportService() {
        stopService(Intent(this, NativeExportService::class.java))
    }

    private fun promptSaveNativeExport(file: File) {
        runOnUiThread {
            try {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_TITLE, "vision-craft-studio-export.mp4")
                }
                pendingNativeExportFile = file
                startActivityForResult(intent, saveReq)
            } catch (error: Exception) {
                pendingNativeExportFile = null
                if (file.exists()) file.delete()
                if (nativeExportFile == file) nativeExportFile = null
                nativeExportBusy.set(false)
                web.evaluateJavascript("window.__nativeExportSaveFailed && window.__nativeExportSaveFailed();", null)
                Toast.makeText(this, "Could not open Save As: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun registerNativeMedia(uris: Array<Uri>?) {
        if (uris == null || uris.isEmpty()) return
        val entries = JSONArray()
        uris.forEach { uri ->
            var name = uri.lastPathSegment ?: "Media"
            var size = 0L
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                    }
                }
            } catch (_: Exception) { }
            synchronized(nativeMediaUriByName) { nativeMediaUriByName[name] = uri.toString() }
            entries.put(JSONObject().put("name", name).put("size", size).put("uri", uri.toString()))
        }
        val payload = entries.toString()
        web.post {
            web.evaluateJavascript("window.__nativeMediaSources = [...(window.__nativeMediaSources || []), ...$payload]; window.__onNativeMediaSourcesChanged && window.__onNativeMediaSourcesChanged();", null)
        }
    }

    inner class SaveBridge {
        @JavascriptInterface
        fun saveBlobStart(name: String, mime: String) {
            runOnUiThread {
                val safe = name.filter { it.isLetterOrDigit() || it in "._- " }.take(120).ifBlank { "export.bin" }
                try {
                    synchronized(this@MainActivity) {
                        try { stream?.close() } catch (_: Exception) {}
                        stream = null
                    }
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = mime.ifBlank { "application/octet-stream" }
                        putExtra(Intent.EXTRA_TITLE, safe)
                    }
                    startActivityForResult(i, saveReq)
                } catch (e: Exception) {
                    web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(false)", null)
                    Toast.makeText(this@MainActivity, "Could not open Save As: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun saveChunk(data: String) {
            try {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                synchronized(this@MainActivity) {
                    val output = stream ?: throw IllegalStateException("Save destination is not ready")
                    output.write(bytes)
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }

        @JavascriptInterface
        fun saveFinish() {
            synchronized(this@MainActivity) {
                try { stream?.flush(); stream?.close() } catch (_: Exception) {}
                stream = null
            }
        }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == galleryReq || req == openReq || req == audioReq) {
            val arr = if (res == Activity.RESULT_OK && data != null) {
                val c = data.clipData
                if (c != null) Array(c.itemCount) { c.getItemAt(it).uri } else data.data?.let { arrayOf(it) }
            } else null

            // Register native content URIs before notifying WebView. This lets the editor
            // resolve native video previews as soon as the file input change event runs.
            if (!arr.isNullOrEmpty()) registerNativeMedia(arr)

            val pendingChooser = chooser
            chooser = null
            pendingChooser?.onReceiveValue(arr)

            // Returning from the native gallery must leave the app in its editor workspace,
            // not on the import/dashboard screen. The file input change handler still imports
            // the selected File objects; this only restores the visible editor page.
            if (req == galleryReq && !arr.isNullOrEmpty()) {
                web.post {
                    if (!isFinishing && !isDestroyed) {
                        web.evaluateJavascript(
                            "(function(){try{if(window.personalStudioNavigation&&window.personalStudioNavigation.activate){window.personalStudioNavigation.activate('edit',false);var s=document.getElementById('pageStatus');if(s)s.textContent='Media returned from gallery. Editor workspace restored.';}}catch(e){}})();",
                            null
                        )
                    }
                }
            }
        } else if (req == saveReq) {
            val nativeFile = pendingNativeExportFile
            if (nativeFile != null) {
                pendingNativeExportFile = null
                if (res == Activity.RESULT_OK && data?.data != null) {
                    try {
                        contentResolver.openOutputStream(data.data!!)?.use { output -> nativeFile.inputStream().use { input -> input.copyTo(output) } }
                            ?: throw IllegalStateException("Android could not open the selected file")
                        web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(true);", null)
                    } catch (error: Exception) {
                        web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(false);", null)
                        Toast.makeText(this, "Could not save export: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                } else web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(false);", null)
                nativeFile.let { if (it.exists()) it.delete() }
                if (nativeExportFile == nativeFile) nativeExportFile = null
                nativeExportBusy.set(false)
                return
            }
            if (res == Activity.RESULT_OK && data?.data != null) {
                try {
                    val output = contentResolver.openOutputStream(data.data!!) ?: throw IllegalStateException("Android could not open the selected file")
                    synchronized(this) { stream = output }
                    web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(true)", null)
                } catch (e: Exception) {
                    web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(false)", null)
                    Toast.makeText(this, "Could not save file: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } else web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(false)", null)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == microphoneReq) {
            val request = pendingWebPermission
            pendingWebPermission = null
            if (request != null) {
                val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (granted) request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else request.deny()
            }
        }
    }

    override fun onPause() {
        nativePlayer?.pause()
        if (::web.isInitialized) web.evaluateJavascript("window.__nativePlaybackPaused && window.__nativePlaybackPaused();", null)
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        // The editor deliberately restarts at the dashboard instead of restoring a stale picker page.
        super.onSaveInstanceState(out)
    }

    private var backDispatchPending = false

    private fun handleNativeExportTimeout() {
        if (!nativeExportBusy.get()) return
        nativeExportSessionId++
        nativeProgressTask?.let { mainHandler.removeCallbacks(it) }
        nativeProgressTask = null
        try {
            nativeTransformer?.cancel()
        } catch (_: Exception) {
        }
        nativeTransformer = null
        nativeExportFile?.let { if (it.exists()) it.delete() }
        nativeExportFile = null
        nativeExportBusy.set(false)
        stopNativeExportService()
        if (::web.isInitialized && !isFinishing && !isDestroyed) {
            web.evaluateJavascript(
                "window.__nativeExportFinished && window.__nativeExportFinished(false, 'Android stopped the export because its background processing time limit was reached.');",
                null
            )
        }
        Toast.makeText(this, "Export stopped by Android background time limit.", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        WhisperModelManager.cancel()
        if (nativeExportTimeoutReceiverRegistered) {
            unregisterReceiver(nativeExportTimeoutReceiver)
            nativeExportTimeoutReceiverRegistered = false
        }
        nativeExportSessionId++
        pendingWebPermission?.deny()
        pendingWebPermission = null
        synchronized(this) { try { stream?.close() } catch (_: Exception) {}; stream = null }
        nativeProgressTask?.let { mainHandler.removeCallbacks(it) }
        nativeTransformer?.cancel()
        nativeTransformer = null
        stopNativeExportService()
        nativeExportFile?.let { if (it.exists()) it.delete() }
        nativeExportFile = null
        nativeExportBusy.set(false)
        nativePlayerView.player = null
        nativePlayer?.release()
        nativePlayer = null
        web.destroy()
        super.onDestroy()
    }
}