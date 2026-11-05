package com.vdl.android.download

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 后台下载期间保存的会话，进程被回收后用于展示“下载已中断”并继续重试。 */
data class DownloadSession(
    val url: String,
    val title: String = "",
    val progress: Float = 0f,
)

/**
 * 以单个 JSON 文件持久化当前下载会话。写入使用临时文件 + 原子替换，
 * 避免进程在写入途中被杀时留下半截文件。
 */
class DownloadSessionStore internal constructor(private val storeFile: File) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, FILE_NAME),
    )

    fun load(): DownloadSession? = synchronized(LOCK) {
        if (!storeFile.isFile) {
            null
        } else {
            runCatching {
                val root = JSONObject(storeFile.readText())
                val url = root.optString("url").trim()
                if (url.isBlank()) {
                    null
                } else {
                    DownloadSession(
                        url = url,
                        title = root.optString("title"),
                        progress = root.optDouble("progress", 0.0)
                            .toFloat()
                            .coerceIn(0f, 100f),
                    )
                }
            }.getOrNull()
        }
    }

    fun save(session: DownloadSession) = synchronized(LOCK) {
        if (session.url.isBlank()) return@synchronized
        val parent = requireNotNull(storeFile.absoluteFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "无法创建下载状态目录" }
        val temp = File.createTempFile("${storeFile.name}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(
                    JSONObject().apply {
                        put("url", session.url)
                        put("title", session.title)
                        put("progress", session.progress.toDouble())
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

    fun clear() = synchronized(LOCK) {
        storeFile.delete()
    }

    private companion object {
        // 多个控制器/服务实例共享同一个文件。
        private val LOCK = Any()
        private const val FILE_NAME = "download_session.json"
    }
}
