package com.personal.aivideostudio

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.Intent
import android.content.ContentValues
import android.provider.MediaStore
import android.provider.Settings
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.provider.OpenableColumns
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.FrameLayout
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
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
import java.util.concurrent.Future
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import org.json.JSONArray
import org.json.JSONObject
import cn.enaium.rnnoise.createRnnoise
import cn.enaium.rnnoise.Rnnoise
import java.io.OutputStream

@UnstableApi
class MainActivity : ComponentActivity() {
    private fun File.lengthRecursivelySafe(): Long = if (isFile) length() else listFiles()?.sumOf { it.lengthRecursivelySafe() } ?: 0L
    private lateinit var web: WebView
    private var webRendererDestroyed = false
    private var rendererRecoveryInProgress = false
    private lateinit var root: FrameLayout
    private lateinit var nativePlayerView: PlayerView
    private var nativePlayer: ExoPlayer? = null
    private var nativePreviewUri: String? = null
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var stream: OutputStream? = null
    private var pendingStreamMediaUri: Uri? = null
    private var streamWriteFailed = false
    private var streamIsVideo = false
    private var pendingNativeExportFile: File? = null
    @Volatile private var lastExportMediaUri: Uri? = null
    private val nativeExportBusy = AtomicBoolean(false)
    private val whisperExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var whisperTranscriptionTask: Future<*>? = null
    @Volatile private var whisperTaskGeneration = 0L
    private val rnnoiseSessions = HashMap<String, Rnnoise>()
    private val pitchShiftSessions = HashMap<String, SonicAudioProcessor>()
    private val nativeMediaUriByName = HashMap<String, String>()
    private val persistableNativeMediaUriByName = HashMap<String, String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var nativeExportTimeoutReceiverRegistered = false
    private val nativeExportTimeoutReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                NativeExportService.ACTION_PROGRESS -> {
                    val progress = intent.getIntExtra(NativeExportService.EXTRA_PROGRESS, 0).coerceIn(0, 99)
                    val message = JSONObject.quote(intent.getStringExtra(NativeExportService.EXTRA_MESSAGE) ?: "Rendering video")
                    if (::web.isInitialized && !isFinishing && !isDestroyed) {
                        web.evaluateJavascript(
                            "window.__nativeExportProgress && window.__nativeExportProgress($progress, $message);",
                            null
                        )
                    }
                }
                NativeExportService.ACTION_COMPLETED -> {
                    val path = intent.getStringExtra(NativeExportService.EXTRA_OUTPUT_PATH).orEmpty()
                    val file = File(path)
                    if (file.isFile && file.length() > 0L) {
                        nativeExportBusy.set(true)
                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        if (::web.isInitialized && !isFinishing && !isDestroyed) {
                            web.evaluateJavascript(
                                "window.__nativeExportFinished && window.__nativeExportFinished(true, 'Native MP4 export finished. Choose where to save it.');",
                                null
                            )
                        }
                        promptSaveNativeExport(file)
                    } else {
                        nativeExportBusy.set(false)
                        if (::web.isInitialized && !isFinishing && !isDestroyed) {
                            web.evaluateJavascript(
                                "window.__nativeExportFinished && window.__nativeExportFinished(false, 'Export completed but the temporary video file is missing.');",
                                null
                            )
                        }
                    }
                }
                NativeExportService.ACTION_FAILED, NativeExportService.ACTION_TIMEOUT -> {
                    nativeExportBusy.set(false)
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    val message = JSONObject.quote(
                        intent.getStringExtra(NativeExportService.EXTRA_MESSAGE) ?: "Native export failed."
                    )
                    if (::web.isInitialized && !isFinishing && !isDestroyed) {
                        web.evaluateJavascript(
                            "window.__nativeExportFinished && window.__nativeExportFinished(false, $message);",
                            null
                        )
                    }
                }
            }
        }
    }
    private var pendingWebPermission: PermissionRequest? = null
    private val saveReq = 4102
    private val openReq = 4103
    private val galleryReq = 4105
    private val audioReq = 4106
    private val microphoneReq = 4104
    private var updateDownloadId = -1L
    private var updateDownloadReceiverRegistered = false
    private fun updatePreferences() = getSharedPreferences("vision_craft_update_state", MODE_PRIVATE)
    private fun persistUpdateDownloadId(id: Long) {
        updateDownloadId = id
        updatePreferences().edit().putLong("download_id", id).apply()
    }
    private fun clearUpdateDownloadId() {
        updateDownloadId = -1L
        updatePreferences().edit().remove("download_id").apply()
    }
    private fun handleUpdateDownloadStatus(downloadId: Long) {
        if (downloadId < 0L || downloadId != updateDownloadId) return
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId))
        if (cursor == null) {
            reportAppUpdateStatus("Update download status is unavailable. Reopen Settings and retry if needed.")
            return
        }
        cursor.use {
            if (!it.moveToFirst()) {
                clearUpdateDownloadId()
                reportAppUpdateStatus("The saved update download could not be found. Check your connection and retry.")
                return
            }
            when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val apkUri = manager.getUriForDownloadedFile(downloadId)
                    if (apkUri == null) {
                        clearUpdateDownloadId()
                        reportAppUpdateStatus("Update download completed, but the APK file could not be opened.")
                    } else {
                        reportAppUpdateStatus("Update downloaded. Android installer is opening.")
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(apkUri, "application/vnd.android.package-archive")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                            clearUpdateDownloadId()
                        } catch (error: Exception) {
                            reportAppUpdateStatus("APK downloaded, but installer could not open: ${error.message ?: "unknown error"}")
                        }
                    }
                }
                DownloadManager.STATUS_FAILED -> {
                    val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    clearUpdateDownloadId()
                    reportAppUpdateStatus("Update download failed (code $reason). Check your internet connection and try again.")
                }
                DownloadManager.STATUS_PAUSED -> reportAppUpdateStatus("Update download is paused while waiting for a connection. Android will resume it when internet returns.")
                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING -> reportAppUpdateStatus("Update download is continuing in the background.")
            }
        }
    }
    private val updateDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (completedId != updateDownloadId) return
            handleUpdateDownloadStatus(completedId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        updateDownloadId = updatePreferences().getLong("download_id", -1L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7301)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ExportMediaStore.cleanupPendingVideos(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (NativeExportService.markInterruptedIfNeeded(this)) {
            cacheDir.listFiles()?.filter { it.name.startsWith("vision-craft-export-") }?.forEach {
                if (it.isFile) it.delete()
            }
        }
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("vision-craft-project-") }
            ?.forEach { it.delete() }
        val exportEvents = IntentFilter().apply {
            addAction(NativeExportService.ACTION_PROGRESS)
            addAction(NativeExportService.ACTION_COMPLETED)
            addAction(NativeExportService.ACTION_FAILED)
            addAction(NativeExportService.ACTION_TIMEOUT)
        }
        ContextCompat.registerReceiver(
            this,
            nativeExportTimeoutReceiver,
            exportEvents,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        nativeExportTimeoutReceiverRegistered = true
        ContextCompat.registerReceiver(
            this,
            updateDownloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        updateDownloadReceiverRegistered = true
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
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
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
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                android.util.Log.i("VCS_DASHBOARD", "WebView page started: " + url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                android.util.Log.i("VCS_DASHBOARD", "WebView page finished: " + url)
                view.evaluateJavascript(
                    "(function(){return JSON.stringify({ready:document.readyState,title:document.title,home:!!document.getElementById('homeScreen'),newProject:!!document.querySelector('[data-home-action=\\\"new\\\"]'),bodyClass:document.body.className,htmlLength:document.documentElement.outerHTML.length})})()"
                ) { result -> android.util.Log.i("VCS_DASHBOARD", "Dashboard DOM status: " + result) }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) {
                    android.util.Log.e("VCS_DASHBOARD", "Main-frame load error " + error.errorCode + ": " + error.description)
                }
            }

            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): android.webkit.WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail
            ): Boolean {
                if (view !== web) return true
                if (rendererRecoveryInProgress) return true
                rendererRecoveryInProgress = true
                webRendererDestroyed = true
                try {
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                } catch (_: Exception) {
                }
                if (!isFinishing) {
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "Editor restarted after a WebView memory failure. The last autosaved project will be restored.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    try {
                        startActivity(
                            Intent(this@MainActivity, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    } finally {
                        finish()
                    }
                }
                return true
            }
        }
        web.addJavascriptInterface(SaveBridge(), "AndroidSave")
        web.addJavascriptInterface(NativeMediaBridge(), "AndroidMedia")
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                val line = "JS " + message.messageLevel() + ": " + message.message() + " (" + message.sourceId() + ":" + message.lineNumber() + ")"
                if (message.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                    android.util.Log.e("VCS_DASHBOARD", line)
                } else {
                    android.util.Log.d("VCS_DASHBOARD", line)
                }
                return true
            }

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
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            // Let Android and third-party document providers resolve audio/* themselves.
                            // Extra MIME allow-lists and LOCAL_ONLY can hide valid M4A, AAC, OPUS,
                            // cloud-backed and vendor-labelled audio documents on some devices.
                            type = "audio/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        }
                        startActivityForResult(i, audioReq)
                    } else {
                        val requestedType = acceptedTypes.firstOrNull() ?: "*/*"
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = requestedType
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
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
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        // Always start at the clean dashboard. Do not restore a stale WebView import/editor page after process recreation.
        web.clearHistory()
        restorePersistedNativeMediaUris()
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        if (updateDownloadId >= 0L) mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed) handleUpdateDownloadStatus(updateDownloadId)
        }, 1200L)
        if (NativeExportService.isActive()) nativeExportBusy.set(true)
        NativeExportService.takeCompletedOutput(this)?.let { completedFile ->
            nativeExportBusy.set(true)
            web.post {
                if (!isFinishing && !isDestroyed) promptSaveNativeExport(completedFile)
                else if (completedFile.exists()) completedFile.delete()
            }
        }
    }

    private fun dp(value: Double): Int = (value * resources.displayMetrics.density).toInt().coerceAtLeast(0)

    private fun ensureNativePlayer(): ExoPlayer {
        val existing = nativePlayer
        if (existing != null) return existing
        return ExoPlayer.Builder(this).build().also { player ->
            player.setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(), true
            )
            player.setHandleAudioBecomingNoisy(true)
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

    private fun reportAppUpdateStatus(message: String) {
        val safeMessage = JSONObject.quote(message)
        mainHandler.post {
            if (::web.isInitialized && !isFinishing && !isDestroyed) {
                web.evaluateJavascript("window.__appUpdateStatus && window.__appUpdateStatus($safeMessage);", null)
            }
        }
    }

    inner class NativeMediaBridge {
        @JavascriptInterface
        @Suppress("DEPRECATION")
        fun getAppVersionCode(): Int {
            val info = packageManager.getPackageInfo(packageName, 0)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt() else info.versionCode
        }

        @JavascriptInterface
        fun getAppVersionName(): String = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        @JavascriptInterface
        fun createNoiseReductionSession(sessionId: String): Boolean {
            if (!sessionId.matches(Regex("^[a-zA-Z0-9_-]{1,64}$"))) return false
            return try {
                synchronized(rnnoiseSessions) {
                    rnnoiseSessions.remove(sessionId)?.close()
                    rnnoiseSessions[sessionId] = createRnnoise()
                }
                true
            } catch (_: Throwable) { false }
        }

        @JavascriptInterface
        fun processNoiseReductionChunk(sessionId: String, inputBase64: String): String {
            if (inputBase64.length > 1_500_000) return ""
            val denoiser = synchronized(rnnoiseSessions) { rnnoiseSessions[sessionId] } ?: return ""
            return try {
                val bytes = Base64.decode(inputBase64, Base64.NO_WRAP)
                if (bytes.size % 4 != 0) return ""
                val input = FloatArray(bytes.size / 4)
                java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(input)
                val output = FloatArray(input.size)
                val frameSize = denoiser.frameSize
                var offset = 0
                while (offset < input.size) {
                    val frameIn = FloatArray(frameSize)
                    val frameOut = FloatArray(frameSize)
                    val count = minOf(frameSize, input.size - offset)
                    input.copyInto(frameIn, 0, offset, offset + count)
                    denoiser.processFrame(frameIn, frameOut)
                    frameOut.copyInto(output, offset, 0, count)
                    offset += count
                }
                val outBytes = java.nio.ByteBuffer.allocate(output.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                output.forEach { outBytes.putFloat(it.coerceIn(-1f, 1f)) }
                Base64.encodeToString(outBytes.array(), Base64.NO_WRAP)
            } catch (_: Throwable) { "" }
        }

        @JavascriptInterface
        fun closeNoiseReductionSession(sessionId: String) {
            synchronized(rnnoiseSessions) { rnnoiseSessions.remove(sessionId)?.close() }
        }

        @JavascriptInterface
        fun createPitchShiftSession(sessionId: String, pitch: Double): Boolean {
            if (!sessionId.matches(Regex("^[a-zA-Z0-9_-]{1,64}$")) || !pitch.isFinite() || pitch !in 0.5..2.0) return false
            return try {
                val processor = SonicAudioProcessor()
                processor.setSpeed(1f)
                processor.setPitch(pitch.toFloat())
                processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
                processor.flush()
                synchronized(pitchShiftSessions) {
                    pitchShiftSessions.remove(sessionId)?.reset()
                    pitchShiftSessions[sessionId] = processor
                }
                true
            } catch (_: Throwable) { false }
        }

        @JavascriptInterface
        fun processPitchShiftChunk(sessionId: String, inputBase64: String): String {
            if (inputBase64.length > 1_500_000) return ""
            return try {
                synchronized(pitchShiftSessions) {
                    val processor = pitchShiftSessions[sessionId] ?: return ""
                    val bytes = Base64.decode(inputBase64, Base64.NO_WRAP)
                    if (bytes.isEmpty() || bytes.size % 4 != 0) return ""
                    val input = java.nio.ByteBuffer.allocateDirect(bytes.size).order(java.nio.ByteOrder.nativeOrder())
                    input.put(bytes)
                    input.flip()
                    processor.queueInput(input)
                    val output = processor.output
                    if (!output.hasRemaining()) return ""
                    val result = ByteArray(output.remaining())
                    output.get(result)
                    Base64.encodeToString(result, Base64.NO_WRAP)
                }
            } catch (_: Throwable) { "" }
        }

        @JavascriptInterface
        fun finishPitchShiftSession(sessionId: String): String {
            return try {
                synchronized(pitchShiftSessions) {
                    val processor = pitchShiftSessions.remove(sessionId) ?: return ""
                    val collected = java.io.ByteArrayOutputStream()
                    processor.queueEndOfStream()
                    var attempts = 0
                    while (!processor.isEnded && attempts++ < 256) {
                        val output = processor.output
                        if (!output.hasRemaining()) break
                        val chunk = ByteArray(output.remaining())
                        output.get(chunk)
                        collected.write(chunk)
                    }
                    val remaining = processor.output
                    if (remaining.hasRemaining()) {
                        val chunk = ByteArray(remaining.remaining())
                        remaining.get(chunk)
                        collected.write(chunk)
                    }
                    processor.reset()
                    Base64.encodeToString(collected.toByteArray(), Base64.NO_WRAP)
                }
            } catch (_: Throwable) { "" }
        }

        @JavascriptInterface
        fun closePitchShiftSession(sessionId: String) {
            synchronized(pitchShiftSessions) { pitchShiftSessions.remove(sessionId)?.reset() }
        }


        @JavascriptInterface
        fun startUpdateDownload(downloadUrl: String): Boolean {
            val parsed = try { Uri.parse(downloadUrl) } catch (_: Exception) { return false }
            if (parsed.scheme != "https" || parsed.host != "github.com" ||
                !parsed.path.orEmpty().startsWith("/attaurrehman91370-bot/Personal-AI-Video/releases/download/") ||
                !parsed.path.orEmpty().endsWith(".apk") || downloadUrl.length > 2048
            ) {
                reportAppUpdateStatus("Update link was rejected because it is not a trusted Vision Craft Studio release.")
                return false
            }
            if (updateDownloadId >= 0L) {
                val downloadManager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                var existingStatus = -1
                downloadManager.query(DownloadManager.Query().setFilterById(updateDownloadId))?.use {
                    if (it.moveToFirst()) existingStatus = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                }
                when (existingStatus) {
                    DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> {
                        reportAppUpdateStatus("An update download is already active. Android will continue it when the connection is available.")
                        return true
                    }
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        handleUpdateDownloadStatus(updateDownloadId)
                        return true
                    }
                    DownloadManager.STATUS_FAILED -> clearUpdateDownloadId()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                runOnUiThread {
                    reportAppUpdateStatus("Allow Vision Craft Studio to install updates, then tap Download and Install again.")
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    } catch (error: Exception) {
                        reportAppUpdateStatus("Could not open Android install permission settings: ${error.message ?: "unknown error"}")
                    }
                }
                return false
            }
            return try {
                getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.resolve("Vision-Craft-Studio-update.apk")?.delete()
                val request = DownloadManager.Request(parsed).apply {
                    setTitle("Vision Craft Studio update")
                    setDescription("Downloading the latest app version")
                    setMimeType("application/vnd.android.package-archive")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setAllowedOverMetered(true)
                    setAllowedOverRoaming(false)
                    setDestinationInExternalFilesDir(this@MainActivity, Environment.DIRECTORY_DOWNLOADS, "Vision-Craft-Studio-update.apk")
                }
                val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                persistUpdateDownloadId(manager.enqueue(request))
                reportAppUpdateStatus("Update download started. Android will show its progress in notifications. Downloads resume automatically after temporary connection loss.")
                true
            } catch (error: Exception) {
                reportAppUpdateStatus("Could not start update download: ${error.message ?: "unknown error"}")
                false
            }
        }
        @JavascriptInterface
        fun analyzeImage(uriText: String, requestId: String) {
            if (!BridgeInputPolicy.isSafeRequestId(requestId) || uriText.length > 4096) return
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
            try { BridgeInputPolicy.validateProjectJson(projectJson) } catch (error: Exception) {
                val message = JSONObject.quote(error.message ?: "Invalid export project data.")
                runOnUiThread { web.evaluateJavascript("window.__nativeExportFinished && window.__nativeExportFinished(false, $message);", null) }
                return false
            }
            if (NativeExportService.isActive()) return false
            if (!nativeExportBusy.compareAndSet(false, true)) return false
            runOnUiThread {
                try {
                    startNativeExportService(projectJson)
                    web.evaluateJavascript(
                        "window.__nativeExportProgress && window.__nativeExportProgress(1, 'Starting background video export');",
                        null
                    )
                } catch (error: Exception) {
                    nativeExportBusy.set(false)
                    val message = JSONObject.quote(error.message ?: "Could not start background export.")
                    web.evaluateJavascript(
                        "window.__nativeExportFinished && window.__nativeExportFinished(false, $message);",
                        null
                    )
                }
            }
            return true
        }

        @JavascriptInterface
        fun cacheUsageBytes(): Long = cacheDir.listFiles()?.sumOf { it.lengthRecursivelySafe() } ?: 0L

        @JavascriptInterface
        fun clearTemporaryCache(): Boolean {
            if (nativeExportBusy.get() || NativeExportService.isActive()) return false
            return cacheDir.listFiles()?.all { it.deleteRecursively() } ?: true
        }

        @JavascriptInterface
        fun hapticFeedback(kind: String) {
            val feedback = when (kind.take(24)) {
                "tick" -> android.view.HapticFeedbackConstants.CLOCK_TICK
                "boundary" -> android.view.HapticFeedbackConstants.LONG_PRESS
                "split" -> android.view.HapticFeedbackConstants.CONTEXT_CLICK
                "delete" -> android.view.HapticFeedbackConstants.LONG_PRESS
                else -> android.view.HapticFeedbackConstants.VIRTUAL_KEY
            }
            mainHandler.post { if (::root.isInitialized) root.performHapticFeedback(feedback) }
        }

        @JavascriptInterface
        fun setKeepScreenOn(keepOn: Boolean) {
            runOnUiThread {
                if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        @JavascriptInterface
        fun shareLastExport(): Boolean {
            val uri = lastExportMediaUri ?: return false
            mainHandler.post {
                try {
                    ExportShareHelper.shareVideo(this@MainActivity, uri)
                } catch (error: Exception) {
                    Toast.makeText(this@MainActivity, "Could not share video: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
            return true
        }

        @JavascriptInterface
        fun cancelNativeExport() {
            runOnUiThread {
                cancelNativeExportService()
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                nativeExportBusy.set(false)
                web.evaluateJavascript(
                    "window.__nativeExportFinished && window.__nativeExportFinished(false, 'Export cancellation requested.');",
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
        }

        @JavascriptInterface
        fun transcribeUploadedAudio(fileName: String, language: String, requestId: String): Boolean {
            if (fileName.length > 256 || !BridgeInputPolicy.isSafeRequestId(requestId)) return false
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
            val taskGeneration = ++whisperTaskGeneration
            whisperTranscriptionTask = whisperExecutor.submit {
                try {
                    val transcript = WhisperTranscriber.transcribe(
                        this@MainActivity.applicationContext,
                        uri,
                        WhisperLanguage.normalize(language)
                    )
                    if (transcript.isBlank()) {
                        deliver(JSONObject().put("error", "Whisper did not detect speech in this audio."))
                    } else {
                        deliver(JSONObject().put("text", transcript))
                    }
                } catch (error: Exception) {
                    deliver(JSONObject().put("error", error.message ?: "Offline Whisper transcription failed."))
                } finally {
                    if (whisperTaskGeneration == taskGeneration) whisperTranscriptionTask = null
                }
            }
            return true
        }

        @JavascriptInterface
        fun cancelWhisperTranscription() {
            whisperTranscriptionTask?.cancel(true)
        }

        @JavascriptInterface
        fun showPlayer(uri: String, x: Double, y: Double, width: Double, height: Double) {
            showNativePreview(uri, x, y, width, height)
        }

        @JavascriptInterface
        fun setPlaybackSpeed(speed: Double) {
            val safeSpeed = if (speed.isFinite()) speed.coerceIn(0.25, 4.0) else 1.0
            runOnUiThread {
                nativePlayer?.setPlaybackParameters(PlaybackParameters(safeSpeed.toFloat()))
            }
        }

        @JavascriptInterface
        fun setPlaybackVolume(volume: Double) {
            val safeVolume = if (volume.isFinite()) volume.coerceIn(0.0, 1.0) else 1.0
            runOnUiThread { nativePlayer?.volume = safeVolume.toFloat() }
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

    private fun startNativeExportService(projectJson: String) {
        val projectFile = File(cacheDir, "vision-craft-project-${System.nanoTime()}.json")
        projectFile.writeText(projectJson, Charsets.UTF_8)
        try {
            val intent = Intent(this, NativeExportService::class.java).apply {
                action = NativeExportService.ACTION_START
                putExtra(NativeExportService.EXTRA_PROJECT_PATH, projectFile.absolutePath)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (error: Exception) {
            projectFile.delete()
            throw error
        }
    }

    private fun cancelNativeExportService() {
        startService(Intent(this, NativeExportService::class.java).apply {
            action = NativeExportService.ACTION_STOP
        })
    }

    private fun promptSaveNativeExport(file: File) {
        lastExportMediaUri = null
        runOnUiThread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val savedUri = ExportMediaStore.saveVideo(this, file, "vision-craft-studio-export.mp4")
                    lastExportMediaUri = savedUri
                    file.delete()
                    web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(true);", null)
                    Toast.makeText(this, "Video saved to Movies/VisionCraftStudio.", Toast.LENGTH_LONG).show()
                } else {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_TITLE, "vision-craft-studio-export.mp4")
                    }
                    pendingNativeExportFile = file
                    startActivityForResult(intent, saveReq)
                }
            } catch (error: Exception) {
                try {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_TITLE, "vision-craft-studio-export.mp4")
                    }
                    pendingNativeExportFile = file
                    startActivityForResult(intent, saveReq)
                    Toast.makeText(this, "MediaStore save was unavailable. Choose a location to keep your export.", Toast.LENGTH_LONG).show()
                } catch (fallbackError: Exception) {
                    pendingNativeExportFile = null
                    if (file.exists()) file.delete()
                    nativeExportBusy.set(false)
                    web.evaluateJavascript("window.__nativeExportSaveFailed && window.__nativeExportSaveFailed();", null)
                    Toast.makeText(this, "Could not save export: ${fallbackError.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun registerNativeMedia(uris: Array<Uri>?, persistableUris: Set<String> = emptySet()) {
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
            if (uri.toString() in persistableUris) {
                synchronized(persistableNativeMediaUriByName) {
                    persistableNativeMediaUriByName[name] = uri.toString()
                }
            }
            entries.put(JSONObject().put("name", name).put("size", size).put("uri", uri.toString()))
        }
        if (persistableUris.isNotEmpty()) savePersistedNativeMediaUris()
        val payload = entries.toString()
        web.post {
            web.evaluateJavascript("window.__nativeMediaSources = [...(window.__nativeMediaSources || []), ...$payload]; window.__onNativeMediaSourcesChanged && window.__onNativeMediaSourcesChanged();", null)
        }
    }

    private fun savePersistedNativeMediaUris() {
        val array = JSONArray()
        synchronized(persistableNativeMediaUriByName) {
            persistableNativeMediaUriByName.forEach { (name, uri) ->
                array.put(JSONObject().put("name", name).put("uri", uri))
            }
        }
        getSharedPreferences("native_media_sources", MODE_PRIVATE)
            .edit()
            .putString("persisted_uris", array.toString())
            .apply()
    }

    private fun restorePersistedNativeMediaUris() {
        val raw = getSharedPreferences("native_media_sources", MODE_PRIVATE)
            .getString("persisted_uris", "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val name = item.optString("name")
                val uriText = item.optString("uri")
                if (name.isBlank() || uriText.isBlank()) continue
                try {
                    val uri = Uri.parse(uriText)
                    contentResolver.openFileDescriptor(uri, "r")?.use {
                        synchronized(nativeMediaUriByName) { nativeMediaUriByName[name] = uriText }
                        synchronized(persistableNativeMediaUriByName) {
                            persistableNativeMediaUriByName[name] = uriText
                        }
                    }
                } catch (_: Exception) {
                    // A provider may revoke a grant; the user can select that file again.
                }
            }
        } catch (_: Exception) {
            getSharedPreferences("native_media_sources", MODE_PRIVATE)
                .edit().remove("persisted_uris").apply()
        }
    }

    inner class SaveBridge {
        @JavascriptInterface
        fun saveBlobStart(name: String, mime: String) {
            runOnUiThread {
                val safe = BridgeInputPolicy.safeFileName(name)
                val safeMime = BridgeInputPolicy.safeMimeType(mime)
                try {
                    synchronized(this@MainActivity) {
                        try { stream?.close() } catch (_: Exception) {}
                        stream = null
                        pendingStreamMediaUri?.let { contentResolver.delete(it, null, null) }
                        pendingStreamMediaUri = null
                        streamWriteFailed = false
                        streamIsVideo = safeMime.startsWith("video/")
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && safeMime.startsWith("video/")) {
                        val values = ContentValues().apply {
                            put(MediaStore.Video.Media.DISPLAY_NAME, safe)
                            put(MediaStore.Video.Media.MIME_TYPE, safeMime)
                            put(MediaStore.Video.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_MOVIES + "/VisionCraftStudio")
                            put(MediaStore.Video.Media.IS_PENDING, 1)
                        }
                        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("Android could not create the exported video entry.")
                        try {
                            val output = contentResolver.openOutputStream(uri, "w")
                                ?: throw IllegalStateException("Android could not open the exported video entry.")
                            synchronized(this@MainActivity) {
                                stream = output
                                pendingStreamMediaUri = uri
                            }
                            lastExportMediaUri = null
                            web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(true)", null)
                            return@runOnUiThread
                        } catch (error: Exception) {
                            contentResolver.delete(uri, null, null)
                            throw error
                        }
                    }
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = safeMime
                        putExtra(Intent.EXTRA_TITLE, safe)
                    }
                    startActivityForResult(intent, saveReq)
                } catch (error: Exception) {
                    web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(false)", null)
                    Toast.makeText(this@MainActivity, "Could not open Save As: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        @JavascriptInterface
        fun saveChunk(data: String) {
            try {
                require(data.length <= 131072) { "Save chunk is too large." }
                val bytes = Base64.decode(data, Base64.DEFAULT)
                synchronized(this@MainActivity) {
                    val output = stream ?: throw IllegalStateException("Save destination is not ready")
                    output.write(bytes)
                }
            } catch (e: Exception) {
                synchronized(this@MainActivity) { streamWriteFailed = true }
                runOnUiThread { Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }

        @JavascriptInterface
        fun saveFinish() {
            val mediaUri: Uri?
            val writeFailed: Boolean
            val notifyVideoSave: Boolean
            synchronized(this@MainActivity) {
                try { stream?.flush(); stream?.close() } catch (_: Exception) { streamWriteFailed = true }
                stream = null
                mediaUri = pendingStreamMediaUri
                pendingStreamMediaUri = null
                writeFailed = streamWriteFailed
                notifyVideoSave = streamIsVideo
                streamWriteFailed = false
                streamIsVideo = false
            }
            if (writeFailed) {
                mediaUri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) {} }
                lastExportMediaUri = null
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        if (notifyVideoSave) web.evaluateJavascript("window.__nativeSaveComplete && window.__nativeSaveComplete(false);", null)
                        Toast.makeText(this@MainActivity, if (notifyVideoSave) "Save failed. The incomplete video was discarded." else "File save failed. The incomplete file was discarded.", Toast.LENGTH_LONG).show()
                    }
                }
                return
            }
            if (mediaUri != null) {
                try {
                    val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    val publishedRows = contentResolver.update(mediaUri, ready, null, null)
                    check(publishedRows > 0) { "Android could not publish the completed video." }
                    lastExportMediaUri = mediaUri
                } catch (error: Exception) {
                    try { contentResolver.delete(mediaUri, null, null) } catch (_: Exception) {}
                    lastExportMediaUri = null
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            if (notifyVideoSave) web.evaluateJavascript("window.__nativeSaveComplete && window.__nativeSaveComplete(false);", null)
                            Toast.makeText(this@MainActivity, "Could not publish saved file: ${error.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                    return
                }
            }
            if (notifyVideoSave) {
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) web.evaluateJavascript("window.__nativeSaveComplete && window.__nativeSaveComplete(true);", null)
                }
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

            // Persist document-picker grants where the provider supports them so
            // the native Whisper bridge can still read a saved voiceover after process restart.
            val persistableUris = if ((req == openReq || req == audioReq) && !arr.isNullOrEmpty()) {
                arr.mapNotNull { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                        uri.toString()
                    } catch (_: Exception) {
                        null
                    }
                }.toSet()
            } else emptySet()

            // Register native content URIs before notifying WebView.
            if (!arr.isNullOrEmpty()) registerNativeMedia(arr, persistableUris)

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
                        lastExportMediaUri = data.data
                        web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(true);", null)
                    } catch (error: Exception) {
                        lastExportMediaUri = null
                        web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(false);", null)
                        Toast.makeText(this, "Could not save export: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                } else web.evaluateJavascript("window.__nativeExportSaved && window.__nativeExportSaved(false);", null)
                nativeFile.let { if (it.exists()) it.delete() }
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            releaseTransientMedia()
        }
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            releaseNativePreviewPlayer()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        releaseTransientMedia()
        releaseNativePreviewPlayer()
    }

    private fun releaseTransientMedia() {
        if (::web.isInitialized && !webRendererDestroyed) {
            try {
                web.evaluateJavascript("window.__releaseTransientMedia && window.__releaseTransientMedia();", null)
            } catch (_: Exception) {
            }
        }
        try { nativePlayer?.pause() } catch (_: Exception) {
        }
    }

    private fun releaseNativePreviewPlayer() {
        try {
            nativePlayer?.release()
        } catch (_: Exception) {
        }
        nativePlayer = null
        nativePreviewUri = null
        if (::nativePlayerView.isInitialized) nativePlayerView.player = null
    }

    override fun onDestroy() {
        synchronized(rnnoiseSessions) { rnnoiseSessions.values.forEach { try { it.close() } catch (_: Throwable) {} }; rnnoiseSessions.clear() }
        synchronized(pitchShiftSessions) { pitchShiftSessions.values.forEach { try { it.reset() } catch (_: Throwable) {} }; pitchShiftSessions.clear() }
        WhisperModelManager.cancel()
        whisperTranscriptionTask?.cancel(true)
        whisperExecutor.shutdownNow()
        if (nativeExportTimeoutReceiverRegistered) {
            unregisterReceiver(nativeExportTimeoutReceiver)
            nativeExportTimeoutReceiverRegistered = false
        }
        if (updateDownloadReceiverRegistered) {
            unregisterReceiver(updateDownloadReceiver)
            updateDownloadReceiverRegistered = false
        }
        pendingWebPermission?.deny()
        pendingWebPermission = null
        synchronized(this) {
            try { stream?.close() } catch (_: Exception) {}
            stream = null
            pendingStreamMediaUri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) {} }
            pendingStreamMediaUri = null
        }
        nativePlayerView.player = null
        nativePlayer?.release()
        nativePlayer = null
        if (!webRendererDestroyed && ::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}