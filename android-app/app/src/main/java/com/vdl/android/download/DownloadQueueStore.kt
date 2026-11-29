package com.vdl.android.download

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * 以单个 JSON 文件持久化下载队列。写入使用临时文件 + 原子替换，
 * 避免进程在写入途中被杀时留下半截文件；损坏的文件按空队列处理。
 */
internal class DownloadQueueStore internal constructor(private val storeFile: File) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, FILE_NAME),
    )

    fun load(): List<QueuedDownload> = synchronized(LOCK) {
        if (!storeFile.isFile) return emptyList()
        runCatching {
            val root = JSONObject(storeFile.readText())
            val array = root.optJSONArray(KEY_ITEMS) ?: return emptyList()
            val items = mutableListOf<QueuedDownload>()
            val keys = mutableSetOf<String>()
            for (index in 0 until array.length()) {
                val json = array.optJSONObject(index) ?: continue
                val url = json.optString("url").trim()
                val videoId = json.optString("videoId").trim()
                val platform = json.optString("platform").trim()
                if (url.isBlank() || videoId.isBlank()) continue
                val item = QueuedDownload(
                    id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
                    url = url,
                    videoId = videoId,
                    platform = platform,
                    title = json.optString("title"),
                    state = stateOf(json.optString("state")),
                    error = json.optString("error"),
                    needsLogin = json.optBoolean("needsLogin"),
                    autoShare = json.optBoolean("autoShare"),
                    addedAt = json.optLong("addedAt"),
                )
                if (keys.add(item.key)) items += item
            }
            items
        }.getOrDefault(emptyList())
    }

    fun save(items: List<QueuedDownload>) = synchronized(LOCK) {
        val parent = requireNotNull(storeFile.absoluteFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "无法创建下载队列目录" }
        val temp = File.createTempFile("${storeFile.name}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(
                    JSONObject().apply {
                        put("version", 1)
                        put(
                            KEY_ITEMS,
                            JSONArray().apply {
                                items.forEach { item -> put(item.toJson()) }
                            },
                        )
                    }.toString().toByteArray(Charsets.UTF_8),
                )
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
                Files.move(
                    temp.toPath(),
                    storeFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            temp.delete()
        }
    }

    private fun QueuedDownload.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("url", url)
        put("videoId", videoId)
        put("platform", platform)
        put("title", title)
        put("state", state.name)
        put("error", error)
        put("needsLogin", needsLogin)
        put("autoShare", autoShare)
        put("addedAt", addedAt)
    }

    private fun stateOf(value: String): QueuedDownloadState =
        QueuedDownloadState.values().firstOrNull { it.name == value }
            ?: QueuedDownloadState.PENDING

    private companion object {
        private val LOCK = Any()
        private const val FILE_NAME = "download_queue.json"
        private const val KEY_ITEMS = "items"
    }
}
