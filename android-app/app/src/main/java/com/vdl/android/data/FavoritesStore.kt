package com.vdl.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 收藏集合。按视频库的稳定标识（媒体库 content URI 或旧文件路径）保存，
 * 与账号无关；删除视频时由 [VideoRepository] 的调用方同时清除收藏。
 */
class FavoritesStore internal constructor(private val storeFile: File) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, FILE_NAME),
    )

    fun readAll(): Set<String> = synchronized(LOCK) { readKeys() }

    /** 设置或取消收藏，返回更新后的完整集合。 */
    fun setFavorite(key: String, favorite: Boolean): Set<String> = synchronized(LOCK) {
        val normalized = key.trim()
        val keys = readKeys().toMutableSet()
        if (normalized.isBlank()) return@synchronized keys.toSet()
        if (favorite) keys += normalized else keys -= normalized
        writeKeys(keys)
        keys.toSet()
    }

    fun remove(key: String): Set<String> = setFavorite(key, false)

    private fun readKeys(): Set<String> {
        if (!storeFile.isFile) return emptySet()
        return runCatching {
            val array = JSONObject(storeFile.readText()).optJSONArray(KEY_KEYS)
                ?: return emptySet()
            buildSet {
                for (index in 0 until array.length()) {
                    val key = array.optString(index).trim()
                    if (key.isNotBlank()) add(key)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun writeKeys(keys: Set<String>) {
        val parent = requireNotNull(storeFile.absoluteFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "无法创建收藏目录" }
        val temp = File.createTempFile("${storeFile.name}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(
                    JSONObject()
                        .put(KEY_KEYS, JSONArray(keys.toList()))
                        .toString()
                        .toByteArray(Charsets.UTF_8),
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

    private companion object {
        private val LOCK = Any()
        private const val FILE_NAME = "favorites.json"
        private const val KEY_KEYS = "keys"
    }
}
