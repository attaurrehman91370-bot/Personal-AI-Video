package com.personal.aivideostudio

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object ExportShareHelper {
    fun shareVideo(context: Context, mediaUri: Uri) {
        require(mediaUri.scheme == "content") { "Only a content URI can be shared." }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, mediaUri)
            clipData = ClipData.newUri(context.contentResolver, "Vision Craft Studio video", mediaUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share exported video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun sharePrivateFile(context: Context, file: File) {
        require(file.isFile && file.length() > 0L) { "The export file is not available." }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        shareVideo(context, uri)
    }
}
