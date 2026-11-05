package com.vdl.android.cloud

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 云端视频库的离线缓存。只保存元数据与缩略图 URL，不包含视频文件或账号令牌。
 * 退出登录/切换账号时由 CloudRepository 立即删除，避免暴露上一个账号的云端列表。
 */
class CloudLibraryCache internal constructor(private val directory: File) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "cloud_cache"),
    )

    private val lock = Any()

    fun load(uid: String): CloudLibrary? = synchronized(lock) {
        val file = fileFor(uid)
        if (!file.isFile) return null
        runCatching {
            val root = JSONObject(file.readText())
            val videosJson = root.optJSONArray("videos") ?: JSONArray()
            val videos = buildList {
                for (index in 0 until videosJson.length()) {
                    videosJson.optJSONObject(index)?.let { add(it.toVideo()) }
                }
            }
            CloudLibrary(
                videos = videos,
                usage = root.optJSONObject("usage").toUsage(),
                limits = root.optJSONObject("limits").toLimits(),
                syncedAt = root.optLong("syncedAt"),
            )
        }.getOrNull()
    }

    fun save(uid: String, library: CloudLibrary) = synchronized(lock) {
        runCatching {
            if (!directory.exists()) directory.mkdirs()
            val root = JSONObject().apply {
                put("syncedAt", library.syncedAt)
                put("usage", library.usage.toJson())
                put("limits", library.limits.toJson())
                put("videos", JSONArray().apply {
                    library.videos.forEach { put(it.toJson()) }
                })
            }
            val target = fileFor(uid)
            val temp = File(directory, "${target.name}.tmp")
            temp.writeText(root.toString())
            if (target.exists() && !target.delete()) error("无法替换云端缓存")
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    fun clear(uid: String) = synchronized(lock) {
        runCatching { fileFor(uid).delete() }
    }

    private fun fileFor(uid: String): File = File(directory, "library_$uid.json")

    private fun CloudVideo.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("status", status)
        put("fileName", fileName)
        put("title", title)
        put("creator", creator)
        put("platform", platform)
        put("durationSeconds", durationSeconds)
        put("likeCount", likeCount)
        put("webpageUrl", webpageUrl)
        put("sourceId", sourceId)
        put("sizeBytes", sizeBytes)
        put("contentType", contentType)
        put("downloadedAt", downloadedAt)
        put("sha256", sha256)
        put("thumbnailUrl", thumbnailUrl.orEmpty())
        put("hasPrivateThumbnail", hasPrivateThumbnail)
    }

    private fun JSONObject.toVideo(): CloudVideo = CloudVideo(
        id = optString("id"),
        status = optString("status"),
        fileName = optString("fileName"),
        title = optString("title"),
        creator = optString("creator"),
        platform = optString("platform"),
        durationSeconds = optLong("durationSeconds"),
        likeCount = optLong("likeCount"),
        webpageUrl = optString("webpageUrl"),
        sourceId = optString("sourceId"),
        sizeBytes = optLong("sizeBytes"),
        contentType = optString("contentType"),
        downloadedAt = optLong("downloadedAt"),
        sha256 = optString("sha256"),
        thumbnailUrl = optString("thumbnailUrl").takeIf { it.isNotBlank() },
        hasPrivateThumbnail = optBoolean("hasPrivateThumbnail"),
    )

    private fun CloudUsage.toJson(): JSONObject = JSONObject().apply {
        put("usedBytes", usedBytes)
        put("reservedBytes", reservedBytes)
    }

    private fun JSONObject?.toUsage(): CloudUsage = CloudUsage(
        usedBytes = this?.optLong("usedBytes") ?: 0L,
        reservedBytes = this?.optLong("reservedBytes") ?: 0L,
    )

    private fun CloudLimits.toJson(): JSONObject = JSONObject().apply {
        put("maxFileBytes", maxFileBytes)
        put("maxThumbnailBytes", maxThumbnailBytes)
        put("userQuotaBytes", userQuotaBytes)
        put("playbackUrlTtlMinutes", playbackUrlTtlMinutes)
    }

    private fun JSONObject?.toLimits(): CloudLimits = CloudLimits(
        maxFileBytes = this?.optLong("maxFileBytes") ?: 0L,
        maxThumbnailBytes = this?.optLong("maxThumbnailBytes") ?: 0L,
        userQuotaBytes = this?.optLong("userQuotaBytes") ?: 0L,
        playbackUrlTtlMinutes = this?.optLong("playbackUrlTtlMinutes") ?: 60L,
    )
}
