package com.personal.aivideostudio

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.util.Base64
import android.view.View
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import java.io.OutputStream

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var stream: OutputStream? = null
    private var pendingWebPermission: PermissionRequest? = null
    private val saveReq = 4102
    private val openReq = 4103
    private val galleryReq = 4105
    private val microphoneReq = 4104

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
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
        web.webChromeClient = object : WebChromeClient() {
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Confirm AI model download")
                    .setMessage(message)
                    .setPositiveButton("Continue") { _, _ -> result.confirm() }
                    .setNegativeButton("Cancel") { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                chooser?.onReceiveValue(null)
                chooser = cb
                return try {
                    val visualMedia = p.acceptTypes?.flatMap { it.split(",") }?.any { it.trim().startsWith("image/") || it.trim().startsWith("video/") } == true
                    if (visualMedia) {
                        val i = Intent(this@MainActivity, GalleryActivity::class.java)
                        startActivityForResult(i, galleryReq)
                    } else {
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = p.acceptTypes?.firstOrNull { it.isNotBlank() } ?: "*/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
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
        setContentView(web)
        if (savedInstanceState == null) web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        else web.restoreState(savedInstanceState)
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
        if (req == galleryReq || req == openReq) {
            val arr = if (res == Activity.RESULT_OK && data != null) {
                val c = data.clipData
                if (c != null) Array(c.itemCount) { c.getItemAt(it).uri } else data.data?.let { arrayOf(it) }
            } else null
            chooser?.onReceiveValue(arr)
            chooser = null
        } else if (req == saveReq) {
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

    override fun onSaveInstanceState(out: Bundle) {
        web.saveState(out)
        super.onSaveInstanceState(out)
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        pendingWebPermission?.deny()
        pendingWebPermission = null
        synchronized(this) { try { stream?.close() } catch (_: Exception) {}; stream = null }
        web.destroy()
        super.onDestroy()
    }
}