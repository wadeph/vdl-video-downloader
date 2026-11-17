package com.vdl.android.data

import android.content.Context
import com.vdl.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 管理用户提供或应用内登录得到的 Netscape 格式 cookie 文件。
 * 文件保存在应用内部存储，仅用于 yt-dlp 的 --cookies 参数。
 */
class CookieStore(context: Context) {

    private val appContext = context.applicationContext
    val cookieFile: File = File(appContext.filesDir, COOKIE_FILE_NAME)

    fun hasCookies(): Boolean = cookieFile.isFile && cookieFile.length() > 0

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
    }
}
