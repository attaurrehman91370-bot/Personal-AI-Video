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
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class GalleryActivity : Activity() {
    private data class MediaItem(val uri: Uri, val name: String, val isVideo: Boolean, val dateAdded: Long, val folderName: String, val relativePath: String)
    private val allItems = mutableListOf<MediaItem>()
    private val items = mutableListOf<MediaItem>()
    private val selected = linkedSetOf<Uri>()
    // Manual-only imports follow the user's tap order. Once Select All is used,
    // imports follow the dedicated bottom-to-top bulk-selection order.
    private var selectAllOrderingActive = false
    private lateinit var grid: GridView
    private lateinit var countButton: Button
    private lateinit var adapter: MediaAdapter
    private lateinit var photosTab: Button
    private lateinit var videosTab: Button
    private lateinit var allTab: Button
    private lateinit var albumButton: Button
    private lateinit var selectAllButton: Button
    private var activeAlbum = "All Albums"
    private val albumNames = mutableListOf("All Albums", "Camera", "Downloads", "WhatsApp", "Images", "Videos")
    private var activeFilter = FILTER_ALL
    private val permissionRequest = 5201
    private val thumbnailExecutor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbnailCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (hasMediaPermission()) showGallery() else requestMediaPermission()
    }

    private fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun hasSelectedOnlyAccess(): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val selected = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        val images = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        val videos = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        return selected && !(images && videos)
    }

    private fun hasMediaPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val images = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        val videos = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        val selectedAccess = Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        return (images && videos) || selectedAccess
    }

    private fun requestMediaPermission() { requestPermissions(requiredPermissions(), permissionRequest) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequest) {
            if (hasMediaPermission()) showGallery() else setContentView(TextView(this).apply {
                text = "Allow photo and video access to choose media.\n\nClose and try again after granting permission."
                textSize = 18f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.BLACK)
                setPadding(28, 48, 28, 28)
                contentDescription = text.toString()
            })
        }
    }

    private fun showGallery() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val heading = TextView(this).apply {
            text = "Select Photos and Videos"
            textSize = 21f
            setTextColor(Color.WHITE)
            setPadding(16, 16, 16, 12)
        }
        root.addView(heading, LinearLayout.LayoutParams(-1, -2))
        if (Build.VERSION.SDK_INT >= 34 && hasSelectedOnlyAccess()) {
            val manageSelected = Button(this).apply {
                text = "Manage selected media"
                contentDescription = "Manage which photos and videos Vision Craft Studio can access"
                setOnClickListener { requestMediaPermission() }
            }
            root.addView(manageSelected, LinearLayout.LayoutParams(-1, 52).apply {
                leftMargin = 12; rightMargin = 12; bottomMargin = 8
            })
        }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(8, 4, 8, 8) }
        photosTab = makeFilterButton("Photos", "Show photos only")
        videosTab = makeFilterButton("Videos", "Show videos only")
        allTab = makeFilterButton("All", "Show all photos and videos")
        tabs.addView(photosTab, LinearLayout.LayoutParams(0, 52, 1f).apply { marginEnd = 5 })
        tabs.addView(videosTab, LinearLayout.LayoutParams(0, 52, 1f).apply { marginEnd = 5 })
        tabs.addView(allTab, LinearLayout.LayoutParams(0, 52, 1f))
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2))

        val albumRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 2, 12, 8)
        }
        albumButton = Button(this).apply {
            text = "Albums"
            contentDescription = "Open Albums. Filter photos and videos by device folder."
            textSize = 15f
            isAllCaps = false
            minHeight = 52
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.WHITE)
            setOnClickListener {
                android.app.AlertDialog.Builder(this@GalleryActivity)
                    .setTitle("Albums")
                    .setItems(albumNames.toTypedArray()) { _, which ->
                        activeAlbum = albumNames.getOrNull(which) ?: "All Albums"
                        text = if (activeAlbum == "All Albums") "Albums" else "Albums: " + activeAlbum
                        contentDescription = "Albums filter. Current album: " + activeAlbum
                        applyCurrentFilters()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        albumRow.addView(albumButton, LinearLayout.LayoutParams(0, 52, 1f).apply { marginEnd = 8 })
        selectAllButton = Button(this).apply {
            text = "Select All"
            contentDescription = "Select all photos and videos in the current album"
            textSize = 15f
            isAllCaps = false
            minHeight = 52
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.WHITE)
            setOnClickListener { toggleSelectAllVisibleItems() }
        }
        albumRow.addView(selectAllButton, LinearLayout.LayoutParams(0, 52, 1f))
        root.addView(albumRow, LinearLayout.LayoutParams(-1, -2))

        photosTab.setOnClickListener { setFilter(FILTER_PHOTOS) }
        videosTab.setOnClickListener { setFilter(FILTER_VIDEOS) }
        allTab.setOnClickListener { setFilter(FILTER_ALL) }

        grid = GridView(this).apply {
            numColumns = 3
            horizontalSpacing = 3
            verticalSpacing = 3
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(3, 3, 3, 3)
            clipToPadding = false
            isVerticalScrollBarEnabled = true
            contentDescription = "Scrollable media gallery. Tap a photo or video to select or deselect it."
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        val emptyView = TextView(this).apply {
            text = "No accessible photos or videos found. Check media permission in Android settings."
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(20, 24, 20, 24)
            contentDescription = text.toString()
            visibility = View.GONE
        }
        root.addView(emptyView, LinearLayout.LayoutParams(-1, 0, 1f))
        grid.emptyView = emptyView
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 10)
            setBackgroundColor(Color.rgb(18, 18, 18))
        }
        countButton = Button(this).apply {
            text = "Import 0 items"
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.WHITE)
            contentDescription = "Import 0 selected photos and 0 selected videos"
            minHeight = 56
            setOnClickListener { returnSelection() }
        }
        bottom.addView(countButton, LinearLayout.LayoutParams(-1, 56))
        bottom.addView(TextView(this).apply {
            text = "Tap a photo or video to select it. Scroll down for more."
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(4, 7, 4, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)

        adapter = MediaAdapter()
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ -> if (position in items.indices) toggleSelection(items[position]) }
        loadMedia()
        updateFilterButtons()
        updateCount()
    }

    private fun makeFilterButton(label: String, description: String) = Button(this).apply {
        text = label
        contentDescription = description
        textSize = 14f
        isAllCaps = false
        minHeight = 52
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(45, 45, 45))
    }

    private fun setFilter(filter: Int) {
        activeFilter = filter
        applyCurrentFilters()
        updateFilterButtons()
    }

    private fun applyCurrentFilters() {
        val byType = when (activeFilter) {
            FILTER_PHOTOS -> allItems.filter { !it.isVideo }
            FILTER_VIDEOS -> allItems.filter { it.isVideo }
            else -> allItems
        }
        val album = activeAlbum
        val byAlbum = when (album) {
            "All Albums" -> byType
            "Camera" -> byType.filter { it.relativePath.contains("DCIM/Camera", true) || it.folderName.equals("Camera", true) }
            "Downloads" -> byType.filter { it.relativePath.contains("Download", true) || it.folderName.equals("Downloads", true) }
            "WhatsApp" -> byType.filter { it.relativePath.contains("WhatsApp", true) || it.folderName.contains("WhatsApp", true) }
            "Images" -> byType.filter { !it.isVideo }
            "Videos" -> byType.filter { it.isVideo }
            else -> byType.filter { it.folderName.equals(album, true) }
        }
        items.clear()
        items.addAll(byAlbum)
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        updateSelectionControls()
    }

    private fun updateAlbumOptions() {
        val discovered = allItems.map { it.folderName }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
        val options = (listOf("All Albums", "Camera", "Downloads", "WhatsApp", "Images", "Videos") + discovered)
            .distinctBy { it.lowercase() }
        val previous = activeAlbum
        albumNames.clear()
        albumNames.addAll(options)
        activeAlbum = albumNames.firstOrNull { it.equals(previous, true) } ?: "All Albums"
        albumButton.text = if (activeAlbum == "All Albums") "Albums" else "Albums: " + activeAlbum
        albumButton.contentDescription = "Open Albums. Current album: " + activeAlbum
        updateSelectionControls()
    }

    private fun updateFilterButtons() {
        val active = Color.rgb(22, 163, 74)
        val inactive = Color.rgb(45, 45, 45)
        photosTab.setBackgroundColor(if (activeFilter == FILTER_PHOTOS) active else inactive)
        videosTab.setBackgroundColor(if (activeFilter == FILTER_VIDEOS) active else inactive)
        allTab.setBackgroundColor(if (activeFilter == FILTER_ALL) active else inactive)
        photosTab.isSelected = activeFilter == FILTER_PHOTOS
        videosTab.isSelected = activeFilter == FILTER_VIDEOS
        allTab.isSelected = activeFilter == FILTER_ALL
    }

    private fun loadMedia() {
        thumbnailExecutor.execute {
            val loaded = mutableListOf<MediaItem>()
            queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, loaded)
            queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, loaded)
            loaded.sortByDescending { it.dateAdded }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                allItems.clear()
                allItems.addAll(loaded)
                updateAlbumOptions()
                applyCurrentFilters()
                updateFilterButtons()
            }
        }
    }

    private fun queryCollection(collection: Uri, isVideo: Boolean, output: MutableList<MediaItem>) {
        val projection = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED)
        if (Build.VERSION.SDK_INT >= 29) {
            projection.add("bucket_display_name")
            projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
        } else {
            projection.add(MediaStore.MediaColumns.DATA)
        }
        try {
            contentResolver.query(collection, projection.toTypedArray(), null, null, "date_added DESC")?.use { c: Cursor ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val bucketCol = c.getColumnIndex("bucket_display_name")
                val pathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val dataCol = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val relativePath = if (pathCol >= 0) c.getString(pathCol).orEmpty() else if (dataCol >= 0) c.getString(dataCol).orEmpty().substringBeforeLast('/', "") else ""
                    val folder = if (bucketCol >= 0) c.getString(bucketCol).orEmpty() else relativePath.trimEnd('/').substringAfterLast('/')
                    output.add(MediaItem(uri, c.getString(nameCol) ?: if (isVideo) "Video" else "Photo", isVideo, c.getLong(dateCol), folder, relativePath))
                }
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) { }
    }

    private fun toggleSelection(item: MediaItem) {
        if (selected.contains(item.uri)) selected.remove(item.uri) else {
            // Do not impose an arbitrary media-count cap. Large selections are limited by
            // available device memory, storage, MediaStore access and WebView processing capacity.
            selected.add(item.uri)
        }
        if (selected.isEmpty()) selectAllOrderingActive = false
        updateCount()
        updateSelectionControls()
        adapter.notifyDataSetChanged()
    }

    private fun toggleSelectAllVisibleItems() {
        if (items.isEmpty()) {
            grid.announceForAccessibility("No media items in this album")
            return
        }
        val allVisibleSelected = items.all { selected.contains(it.uri) }
        if (allVisibleSelected) {
            items.forEach { selected.remove(it.uri) }
            grid.announceForAccessibility("All media in this album unselected")
        } else {
            // Add from the bottom of the visible grid to the top. Individual items
            // can still be toggled without changing the selection of other items.
            // Select All always establishes the gallery's bottom-to-top import order.
            // Reinsert visible items in that order while preserving selections in other albums.
            items.forEach { selected.remove(it.uri) }
            items.asReversed().forEach { selected.add(it.uri) }
            selectAllOrderingActive = true
            grid.announceForAccessibility(items.size.toString() + " media items selected in this album")
        }
        updateCount()
        updateSelectionControls()
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionControls() {
        if (!::selectAllButton.isInitialized) return
        val allVisibleSelected = items.isNotEmpty() && items.all { selected.contains(it.uri) }
        selectAllButton.text = if (allVisibleSelected) "Unselect All" else "Select All"
        selectAllButton.contentDescription = if (allVisibleSelected) {
            "Unselect all " + items.size + " photos and videos in the current album"
        } else {
            "Select all " + items.size + " photos and videos in the current album. " +
                items.count { selected.contains(it.uri) } + " currently selected"
        }
        selectAllButton.isEnabled = items.isNotEmpty()
        selectAllButton.alpha = if (items.isEmpty()) 0.55f else 1f
    }

    private fun updateCount() {
        val chosen = selected.mapNotNull { uri -> allItems.firstOrNull { it.uri == uri } }
        val photoCount = chosen.count { !it.isVideo }
        val videoCount = chosen.count { it.isVideo }
        val total = photoCount + videoCount
        countButton.text = "Import " + total + (if (total == 1) " item" else " items")
        countButton.contentDescription = "Import " + total + " selected media items: " + photoCount + " photos and " + videoCount + " videos"
        countButton.isEnabled = selected.isNotEmpty()
        countButton.alpha = if (selected.isEmpty()) 0.55f else 1f
    }

    private fun returnSelection() {
        if (selected.isEmpty()) {
            android.widget.Toast.makeText(this, "Select at least one photo or video first.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // Manual-only selection preserves tap order. Select All uses the fixed
        // bottom-to-top gallery order, regardless of individual deselections.
        val uris = if (selectAllOrderingActive) {
            val selectedUris = selected.toSet()
            allItems.asReversed().map { it.uri }.filter { selectedUris.contains(it) }
        } else {
            selected.toList().filter { uri -> allItems.any { it.uri == uri } }
        }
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
            val frame = (convertView as? FrameLayout) ?: FrameLayout(this@GalleryActivity).apply { layoutParams = AbsListViewParams() }
            val image = (frame.getChildAt(0) as? ImageView) ?: ImageView(this@GalleryActivity).also {
                it.scaleType = ImageView.ScaleType.CENTER_CROP
                it.setBackgroundColor(Color.rgb(38, 38, 38))
                it.isClickable = false
                it.isFocusable = false
                frame.addView(it, FrameLayout.LayoutParams(-1, -1))
            }
            val cacheKey = item.uri.toString()
            image.tag = cacheKey
            val cached = thumbnailCache.get(cacheKey)
            if (cached != null && !cached.isRecycled) image.setImageBitmap(cached) else {
                image.setImageDrawable(null)
                thumbnailExecutor.execute {
                    val bitmap = try {
                        if (Build.VERSION.SDK_INT >= 29) contentResolver.loadThumbnail(item.uri, Size(240, 240), null)
                        else if (item.isVideo) MediaStore.Video.Thumbnails.getThumbnail(contentResolver, ContentUris.parseId(item.uri), MediaStore.Video.Thumbnails.MINI_KIND, null)
                        else {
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
                        mainHandler.post { if (image.tag == cacheKey && !isFinishing) image.setImageBitmap(bitmap) }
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
            badge.isClickable = false
            badge.isFocusable = false
            frame.contentDescription = (if (item.isVideo) "Video: " else "Photo: ") + item.name + ". " + (if (isSelected) "Selected." else "Not selected.") + " Double tap to change selection."
            frame.isFocusable = true
            frame.isClickable = true
            frame.setOnClickListener { toggleSelection(item) }
            frame.setOnLongClickListener { toggleSelection(item); true }
            return frame
        }
    }

    override fun onDestroy() {
        thumbnailExecutor.shutdownNow()
        thumbnailCache.evictAll()
        super.onDestroy()
    }

    private fun AbsListViewParams() = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, (132 * resources.displayMetrics.density).toInt())

    companion object {
        private const val FILTER_PHOTOS = 0
        private const val FILTER_VIDEOS = 1
        private const val FILTER_ALL = 2
    }
}
