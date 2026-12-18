package com.personal.aivideostudio

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

class GalleryActivity : Activity() {
    private data class MediaItem(val uri: Uri, val name: String, val isVideo: Boolean)
    private val items = mutableListOf<MediaItem>()
    private val selected = linkedSetOf<Uri>()
    private lateinit var grid: GridView
    private lateinit var countButton: Button
    private lateinit var adapter: MediaAdapter
    private val permissionRequest = 5201
    private val thumbnailExecutor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbnailCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (hasMediaPermission()) showGallery() else requestMediaPermission()
    }

    private fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun hasMediaPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val images = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        val videos = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        val selectedAccess = Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        return (images && videos) || selectedAccess
    }

    private fun requestMediaPermission() {
        requestPermissions(requiredPermissions(), permissionRequest)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequest) {
            if (hasMediaPermission()) showGallery() else {
                setContentView(TextView(this).apply {
                    text = "Allow photo and video access to choose media.\n\nClose and try again after granting permission."
                    textSize = 18f
                    setTextColor(Color.BLACK)
                    setPadding(28, 48, 28, 28)
                    contentDescription = text.toString()
                })
            }
        }
    }

    private fun showGallery() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val heading = TextView(this).apply {
            text = "Recent photos and videos"
            textSize = 20f
            setTextColor(Color.BLACK)
            setPadding(16, 18, 16, 12)
            contentDescription = "Recent photos and videos"
        }
        root.addView(heading, LinearLayout.LayoutParams(-1, -2))
        grid = GridView(this).apply {
            numColumns = 3
            horizontalSpacing = 3
            verticalSpacing = 3
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(3, 3, 3, 3)
            clipToPadding = false
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 9, 14, 9)
            setBackgroundColor(Color.WHITE)
        }
        countButton = Button(this).apply {
            text = "Add 0"
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(220, 38, 38))
            contentDescription = "Add 0 selected photos or videos"
            setOnClickListener { returnSelection() }
        }
        bottom.addView(countButton, LinearLayout.LayoutParams(-2, 54))
        val hint = TextView(this).apply {
            text = "Tap items to select"
            textSize = 13f
            setTextColor(Color.DKGRAY)
            setPadding(14, 0, 0, 0)
        }
        bottom.addView(hint, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        adapter = MediaAdapter()
        grid.adapter = adapter
        loadMedia()
        grid.setOnItemClickListener { _, _, position, _ -> toggleSelection(items[position]) }
    }

    private fun loadMedia() {
        thumbnailExecutor.execute {
            val loaded = mutableListOf<MediaItem>()
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.Files.FileColumns.DISPLAY_NAME
            )
            val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
            val args = arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
            )
            try {
                contentResolver.query(collection, projection, selection, args, "${MediaStore.Files.FileColumns.DATE_ADDED} DESC")?.use { c: Cursor ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val typeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val type = c.getInt(typeCol)
                        val base = if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        loaded.add(MediaItem(ContentUris.withAppendedId(base, id), c.getString(nameCol) ?: "Media", type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO))
                    }
                }
            } catch (_: Exception) { }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                items.clear()
                items.addAll(loaded)
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun toggleSelection(item: MediaItem) {
        if (selected.contains(item.uri)) selected.remove(item.uri) else {
            val chosen = selected.mapNotNull { uri -> items.firstOrNull { it.uri == uri } }
            val videoCount = chosen.count { it.isVideo }
            val photoCount = chosen.count { !it.isVideo }
            if ((item.isVideo && videoCount >= 12) || (!item.isVideo && photoCount >= 150)) {
                android.widget.Toast.makeText(this, if (item.isVideo) "Maximum 12 videos." else "Maximum 150 photos.", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            selected.add(item.uri)
        }
        val chosen = selected.mapNotNull { uri -> items.firstOrNull { it.uri == uri } }
        val photoCount = chosen.count { !it.isVideo }
        val videoCount = chosen.count { it.isVideo }
        countButton.text = "Add ${selected.size}"
        countButton.contentDescription = "Add ${selected.size} selected items: ${photoCount} photos and ${videoCount} videos"
        adapter.notifyDataSetChanged()
    }

    private fun returnSelection() {
        if (selected.isEmpty()) return
        val uris = selected.toList()
        val result = Intent().apply {
            data = uris.first()
            clipData = android.content.ClipData.newUri(contentResolver, "Selected media", uris.first()).also { clip ->
                uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private inner class MediaAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].uri.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = items[position]
            val frame = (convertView as? FrameLayout) ?: FrameLayout(this@GalleryActivity).apply {
                layoutParams = AbsListViewParams()
            }
            val image = (frame.getChildAt(0) as? ImageView) ?: ImageView(this@GalleryActivity).also {
                it.scaleType = ImageView.ScaleType.CENTER_CROP
                it.setBackgroundColor(Color.rgb(38, 38, 38))
                frame.addView(it, FrameLayout.LayoutParams(-1, -1))
            }
            val cacheKey = item.uri.toString()
            image.tag = cacheKey
            val cached = thumbnailCache.get(cacheKey)
            if (cached != null && !cached.isRecycled) {
                image.setImageBitmap(cached)
            } else {
                image.setImageDrawable(null)
                thumbnailExecutor.execute {
                    val bitmap = try {
                        if (Build.VERSION.SDK_INT >= 29) {
                            contentResolver.loadThumbnail(item.uri, Size(240, 240), null)
                        } else if (item.isVideo) {
                            MediaStore.Video.Thumbnails.getThumbnail(
                                contentResolver,
                                ContentUris.parseId(item.uri),
                                MediaStore.Video.Thumbnails.MINI_KIND,
                                null
                            )
                        } else {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                            var sample = 1
                            while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 480) sample *= 2
                            val options = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1); inPreferredConfig = Bitmap.Config.RGB_565 }
                            contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        }
                    } catch (_: Exception) { null }
                    if (bitmap != null) {
                        thumbnailCache.put(cacheKey, bitmap)
                        mainHandler.post {
                            if (image.tag == cacheKey && !isFinishing) image.setImageBitmap(bitmap)
                        }
                    }
                }
            }
            val badge = (frame.getChildAt(1) as? TextView) ?: TextView(this@GalleryActivity).also {
                it.gravity = Gravity.CENTER
                it.textSize = 16f
                it.setTextColor(Color.WHITE)
                it.setBackgroundColor(Color.argb(190, 0, 0, 0))
                val lp = FrameLayout.LayoutParams(34, 34, Gravity.TOP or Gravity.END)
                lp.setMargins(5, 5, 5, 5)
                frame.addView(it, lp)
            }
            val isSelected = selected.contains(item.uri)
            badge.text = if (isSelected) "✓" else if (item.isVideo) "▶" else ""
            badge.contentDescription = if (isSelected) "Selected" else if (item.isVideo) "Video" else "Not selected"
            frame.contentDescription = "${if (item.isVideo) "Video" else "Photo"}: ${item.name}. ${if (isSelected) "Selected" else "Not selected"}. Double tap to change selection."
            frame.isFocusable = true
            frame.isClickable = true
            return frame
        }
    }

    override fun onDestroy() {
        thumbnailExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun AbsListViewParams() = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, 132)
}
