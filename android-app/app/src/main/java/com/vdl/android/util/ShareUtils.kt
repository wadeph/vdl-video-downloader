package com.vdl.android.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.vdl.android.R
import com.vdl.android.data.VideoItem

object ShareUtils {

    fun share(context: Context, item: VideoItem) {
        val uri = uriFor(context, item)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(item.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, context.getString(R.string.share_chooser)),
        )
    }

    fun play(context: Context, item: VideoItem) {
        val uri = uriFor(context, item)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            clipData = ClipData.newRawUri(item.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    /** 媒体库条目直接使用 content URI；旧文件通过 FileProvider 授权。 */
    private fun uriFor(context: Context, item: VideoItem): Uri {
        item.uri?.let { return Uri.parse(it) }
        val file = requireNotNull(item.file) { "video has no readable source" }
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
    }
}
