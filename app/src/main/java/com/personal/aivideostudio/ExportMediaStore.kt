package com.personal.aivideostudio

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object ExportMediaStore {
    fun cleanupPendingVideos(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val projection = arrayOf(MediaStore.Video.Media._ID)
        val selection = MediaStore.Video.Media.IS_PENDING + " = 1 AND " +
            MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?"
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf("%VisionCraftStudio%"),
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            while (cursor.moveToNext()) {
                val uri = Uri.withAppendedPath(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idColumn).toString()
                )
                context.contentResolver.delete(uri, null, null)
            }
        }
    }

    fun saveVideo(context: Context, source: File, displayName: String): Uri {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "MediaStore relative-path export requires Android 10 or later."
        }
        require(source.isFile && source.length() > 0L) { "The completed export file is missing or empty." }
        val safeName = displayName
            .filter { it.isLetterOrDigit() || it in "._- " }
            .take(120)
            .ifBlank { "vision-craft-export.mp4" }
            .let { if (it.endsWith(".mp4", ignoreCase = true)) it else "$it.mp4" }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VisionCraftStudio")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Android could not create a Movies/VisionCraftStudio media entry.")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Android could not open the new video entry.")
            val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            val publishedRows = resolver.update(uri, ready, null, null)
            check(publishedRows > 0) { "Android could not publish the completed video to Movies/VisionCraftStudio." }
            return uri
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }
}
