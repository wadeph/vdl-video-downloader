package com.vdl.android.data

import android.content.Context
import android.net.Uri
import com.vdl.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 管理用户导入的 Netscape 格式 cookie 文件。
 * 文件保存在应用内部存储，仅用于 yt-dlp 的 --cookies 参数。
 */
class CookieStore(context: Context) {

    private val appContext = context.applicationContext
    val cookieFile: File = File(appContext.filesDir, COOKIE_FILE_NAME)

    fun hasCookies(): Boolean = cookieFile.isFile && cookieFile.length() > 0

    suspend fun importFrom(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val temp = File(appContext.filesDir, "$COOKIE_FILE_NAME.tmp")
            val input = appContext.contentResolver.openInputStream(uri)
                ?: error(appContext.getString(R.string.cookie_error_read))
            input.use { source ->
                temp.outputStream().use { target -> source.copyTo(target) }
            }

            if (temp.length() == 0L) {
                temp.delete()
                error(appContext.getString(R.string.cookie_error_empty))
            }
            if (temp.length() > MAX_FILE_SIZE) {
                temp.delete()
                error(appContext.getString(R.string.cookie_error_too_large))
            }

            val text = temp.readText()
            if (!CookieText.isValid(text.take(64_000))) {
                temp.delete()
                error(appContext.getString(R.string.cookie_error_format))
            }

            val normalized = CookieText.normalize(text)
            if (normalized != text) temp.writeText(normalized)
            commit(temp)
            Unit
        }
    }

    suspend fun saveText(text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = CookieText.normalize(text)
            if (!CookieText.isValid(normalized)) {
                error(appContext.getString(R.string.cookie_error_invalid))
            }
            val temp = File(appContext.filesDir, "$COOKIE_FILE_NAME.tmp")
            temp.writeText(normalized)
            commit(temp)
            Unit
        }
    }

    private fun commit(temp: File) {
        if (cookieFile.exists() && !cookieFile.delete()) {
            temp.delete()
            error(appContext.getString(R.string.cookie_error_replace))
        }
        if (!temp.renameTo(cookieFile)) {
            temp.copyTo(cookieFile, overwrite = true)
            temp.delete()
        }
    }

    fun clear() {
        cookieFile.delete()
    }

    companion object {
        private const val COOKIE_FILE_NAME = "cookies.txt"
        private const val MAX_FILE_SIZE = 5L * 1024 * 1024
    }
}
