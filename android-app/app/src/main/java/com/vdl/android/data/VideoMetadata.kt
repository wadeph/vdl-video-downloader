package com.vdl.android.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 下载时从平台获取的信息，视频库用它展示创作者、平台、时长、点赞数与原链接。 */
data class VideoMetadata(
    val title: String = "",
    val creator: String = "",
    val platform: String = "",
    val durationSeconds: Long = 0L,
    val likeCount: Long = 0L,
    val webpageUrl: String = "",
    val thumbnailUrl: String = "",
    val remoteId: String = "",
    /** 上传到云端后记录的视频 ID，用于本机文件与云端记录合并。 */
    val cloudId: String = "",
)

/**
 * 按视频文件名保存元数据。旧版本下载的视频没有记录，读取时回退到文件名。
 * 使用单个 JSON 文件，避免为每个视频引入数据库。
 */
class VideoMetadataStore internal constructor(private val storeFile: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, FILE_NAME))

    fun readAll(): Map<String, VideoMetadata> = synchronized(LOCK) {
        if (!storeFile.isFile) return emptyMap()
        runCatching {
            val videos = readRoot().optJSONObject(KEY_VIDEOS) ?: return emptyMap()
            buildMap {
                videos.keys().forEach { fileName ->
                    videos.optJSONObject(fileName)?.let { put(fileName, it.toMetadata()) }
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun put(fileName: String, metadata: VideoMetadata) {
        update(fileName) { metadata }
    }

    /** Read-modify-write must share the same lock across repositories and workers. */
    fun update(fileName: String, transform: (VideoMetadata?) -> VideoMetadata) = synchronized(LOCK) {
        val root = readRoot()
        val videos = root.optJSONObject(KEY_VIDEOS)
            ?: JSONObject().also { root.put(KEY_VIDEOS, it) }
        val current = videos.optJSONObject(fileName)?.toMetadata()
        videos.put(fileName, transform(current).toJson())
        writeRoot(root)
    }

    fun remove(fileName: String) = synchronized(LOCK) {
        val root = readRoot()
        val videos = root.optJSONObject(KEY_VIDEOS) ?: return@synchronized
        videos.remove(fileName)
        writeRoot(root)
    }

    // Mutations must not silently replace an unreadable index with an empty one.
    private fun readRoot(): JSONObject =
        if (storeFile.isFile) JSONObject(storeFile.readText()) else JSONObject()

    private fun writeRoot(root: JSONObject) {
        val parent = requireNotNull(storeFile.absoluteFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "无法创建元数据目录" }
        val temp = File.createTempFile("${storeFile.name}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(root.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(),
                    storeFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), storeFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
    }

    private fun JSONObject.toMetadata(): VideoMetadata = VideoMetadata(
        title = optString("title"),
        creator = optString("creator"),
        platform = optString("platform"),
        durationSeconds = optLong("durationSeconds"),
        likeCount = optLong("likeCount"),
        webpageUrl = optString("webpageUrl"),
        thumbnailUrl = optString("thumbnailUrl"),
        remoteId = optString("remoteId"),
        cloudId = optString("cloudId"),
    )

    private fun VideoMetadata.toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("creator", creator)
        put("platform", platform)
        put("durationSeconds", durationSeconds)
        put("likeCount", likeCount)
        put("webpageUrl", webpageUrl)
        put("thumbnailUrl", thumbnailUrl)
        put("remoteId", remoteId)
        put("cloudId", cloudId)
    }

    companion object {
        // Every VideoRepository/CloudUploadWorker creates its own store instance.
        // A per-instance lock cannot protect their shared JSON file.
        private val LOCK = Any()
        private const val FILE_NAME = "video_metadata.json"
        private const val KEY_VIDEOS = "videos"
    }
}
