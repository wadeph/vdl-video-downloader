package com.vdl.android.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.util.Locale

/** 媒体库中的一条视频记录；[uri] 可直接用于播放、分享和读取。 */
data class MediaEntry(
    val uri: String,
    val displayName: String,
    val sizeBytes: Long,
    val dateMillis: Long,
)

/**
 * 系统媒体库 Movies/VDL 的读写封装。
 *
 * 下载完成的视频发布到这里后，相册与文件管理器可以直接看到，卸载应用也不会删除。
 * 仅 Android 10（API 29）及以上使用；更低版本继续沿用应用专属目录。
 */
object MediaLibrary {

    const val RELATIVE_PATH = "Movies/VDL/"
    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts",
    )

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun query(context: Context): List<MediaEntry> {
        if (!isSupported()) return emptyList()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATE_MODIFIED,
        )
        val selection =
            "${MediaStore.Video.Media.RELATIVE_PATH} = ? AND ${MediaStore.Video.Media.IS_PENDING} = 0"
        val result = mutableListOf<MediaEntry>()
        runCatching {
            context.contentResolver.query(
                collection(),
                projection,
                selection,
                arrayOf(RELATIVE_PATH),
                "${MediaStore.Video.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1) ?: continue
                    val size = cursor.getLong(2)
                    val date = maxOf(cursor.getLong(3), cursor.getLong(4)) * 1000L
                    result += MediaEntry(
                        uri = ContentUris.withAppendedId(collection(), id).toString(),
                        displayName = name,
                        sizeBytes = size,
                        dateMillis = date,
                    )
                }
            }
        }
        return result
    }

    /**
     * 把 [file] 的字节写入媒体库。发布期间标记 IS_PENDING，其他应用不会看到半成品；
     * 失败时清理占位记录并返回 null，调用方应保留原文件。
     */
    fun publish(
        context: Context,
        file: File,
        displayName: String,
        dateMillis: Long = System.currentTimeMillis(),
    ): MediaEntry? {
        if (!isSupported() || !file.isFile || file.length() <= 0L) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, mimeTypeOf(displayName))
            put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Video.Media.IS_PENDING, 1)
            put(MediaStore.Video.Media.DATE_ADDED, dateMillis / 1000L)
            put(MediaStore.Video.Media.DATE_MODIFIED, dateMillis / 1000L)
        }
        val uri = runCatching { resolver.insert(collection(), values) }.getOrNull() ?: return null
        return try {
            val copied = resolver.openOutputStream(uri, "w")?.use { output ->
                file.inputStream().use { input -> input.copyTo(output, BUFFER_SIZE) }
                true
            } ?: false
            if (!copied) throw IllegalStateException("cannot open media output")
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                null,
                null,
            )
            MediaEntry(uri.toString(), displayName, file.length(), dateMillis)
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /** 删除媒体库条目；已被其他应用删除时返回 false。 */
    fun delete(context: Context, uri: String): Boolean {
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        return runCatching { context.contentResolver.delete(parsed, null, null) > 0 }
            .getOrDefault(false)
    }

    fun exists(context: Context, uri: String): Boolean {
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        return runCatching {
            context.contentResolver.query(
                parsed,
                arrayOf(MediaStore.Video.Media._ID),
                null,
                null,
                null,
            )?.use { it.count > 0 } ?: false
        }.getOrDefault(false)
    }

    /** 同名文件已存在时追加 (2)、(3) …，保留扩展名。 */
    fun uniqueName(desired: String, takenNames: Set<String>): String {
        if (desired !in takenNames) return desired
        val base = desired.substringBeforeLast('.', desired)
        val extension = desired.substringAfterLast('.', "")
        var index = 2
        while (index < 1000) {
            val candidate = if (extension.isBlank()) {
                "$base ($index)"
            } else {
                "$base ($index).$extension"
            }
            if (candidate !in takenNames) return candidate
            index += 1
        }
        return "$base-${System.currentTimeMillis()}" +
            if (extension.isBlank()) "" else ".$extension"
    }

    fun isMediaFileName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT) in MEDIA_EXTENSIONS

    fun mimeTypeOf(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (extension) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "m4v" -> "video/x-m4v"
            "avi" -> "video/x-msvideo"
            "flv" -> "video/x-flv"
            "ts" -> "video/mp2t"
            else -> "video/mp4"
        }
    }

    @Suppress("DEPRECATION")
    private fun collection(): Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    private const val BUFFER_SIZE = 64 * 1024
}
