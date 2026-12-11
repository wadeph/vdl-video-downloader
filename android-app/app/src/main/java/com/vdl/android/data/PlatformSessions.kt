package com.vdl.android.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 单个平台在共享 cookies.txt 中的增删改。
 *
 * App 只保存一份 cookies.txt（yt-dlp 的 --cookies 参数），但设置页按平台管理：
 * 更新或移除 YouTube 会话时，Instagram 与 X 的行必须原样保留。
 */
object PlatformSessions {

    /** 只保留目标平台的 Cookie 行，用于“添加/更新”时避免带入其他平台的旧会话。 */
    fun filterForPlatform(netscape: String, platform: String): String =
        render(cookieLines(netscape).filter { CookieText.platformOfDomain(it.domain) == platform })

    /** 移除目标平台，其他平台与无法识别的行原样保留。 */
    fun withoutPlatform(netscape: String, platform: String): String =
        render(cookieLines(netscape).filter { CookieText.platformOfDomain(it.domain) != platform })

    /**
     * 更新会话前先移除同平台旧的登录 Cookie。
     * 浏览器导出与 WebView 登录可能使用不同子域，留下多个同名 sessionid；
     * 服务端可能选中旧值，导致“已登录但仍被判为受限”。
     */
    fun withoutSessionCookies(netscape: String, platform: String): String {
        val names = sessionCookieNames(platform)
        if (names.isEmpty()) return render(cookieLines(netscape))
        return render(
            cookieLines(netscape).filterNot { line ->
                CookieText.platformOfDomain(line.domain) == platform && line.name in names
            },
        )
    }

    private fun sessionCookieNames(platform: String): Set<String> = when (platform) {
        CookieText.PLATFORM_INSTAGRAM -> setOf("sessionid")
        CookieText.PLATFORM_X -> setOf("auth_token")
        else -> emptySet()
    }

    fun hasCookieLines(netscape: String): Boolean = cookieLines(netscape).isNotEmpty()

    private data class CookieLine(val domain: String, val name: String, val text: String)

    private fun cookieLines(netscape: String): List<CookieLine> {
        val lines = mutableListOf<CookieLine>()
        CookieText.normalize(netscape).lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank()) return@forEach
            val content = line.removePrefix("#HttpOnly_")
            if (content.startsWith("#")) return@forEach
            val parts = content.split('\t')
            if (parts.size < 7) return@forEach
            lines += CookieLine(parts[0], parts[5], line)
        }
        return lines
    }

    private fun render(lines: List<CookieLine>): String = buildString {
        append("# Netscape HTTP Cookie File\n")
        lines.forEach { append(it.text).append('\n') }
    }
}

sealed interface SessionSaveResult {
    data object Saved : SessionSaveResult

    /** 内容里没有任何平台会话。 */
    data object Invalid : SessionSaveResult

    /** 内容是别的平台的会话，调用方应提示不匹配并停留在当前平台设置页。 */
    data class WrongPlatform(val detected: Set<String>) : SessionSaveResult

    data class Failed(val message: String) : SessionSaveResult
}

/** 按平台读写应用私有的 cookies.txt。 */
class PlatformSessionStore(context: Context) {

    private val cookieStore = CookieStore(context.applicationContext)

    fun savedPlatforms(): Set<String> = runCatching {
        val file = cookieStore.cookieFile
        if (file.isFile) CookieText.connectedPlatforms(file.readText()) else emptySet()
    }.getOrDefault(emptySet())

    fun hasSession(platform: String): Boolean = platform in savedPlatforms()

    /**
     * 保存某个平台的会话。支持 WebView / cURL 的 Cookie 头，也支持完整 cookies.txt。
     * 传入其他平台的内容时返回 [SessionSaveResult.WrongPlatform]，不写入任何内容。
     */
    suspend fun save(text: String, platform: String): SessionSaveResult =
        withContext(Dispatchers.IO) {
            val normalized = CookieText.normalize(text)
            if (normalized.isBlank()) return@withContext SessionSaveResult.Invalid

            val netscape = if (normalized.contains('\t')) {
                if (!CookieText.isValid(normalized)) return@withContext SessionSaveResult.Invalid
                val detected = CookieText.connectedPlatforms(normalized)
                when {
                    platform in detected -> PlatformSessions.filterForPlatform(normalized, platform)
                    detected.isNotEmpty() -> return@withContext SessionSaveResult.WrongPlatform(detected)
                    else -> return@withContext SessionSaveResult.Invalid
                }
            } else {
                val header = CookieText.extractCookieHeader(normalized)
                val detected = CookieText.platformOf(header)
                    ?: return@withContext SessionSaveResult.Invalid
                if (detected != platform) {
                    return@withContext SessionSaveResult.WrongPlatform(setOf(detected))
                }
                CookieText.toNetscape(header, CookieText.domainsFor(platform))
            }

            val existing = readExisting()
            val cleaned = if (CookieText.isValid(existing)) {
                PlatformSessions.withoutSessionCookies(existing, platform)
            } else {
                existing
            }
            val merged = if (CookieText.isValid(cleaned)) {
                CookieText.mergeNetscape(cleaned, netscape)
            } else {
                netscape
            }
            cookieStore.saveText(merged).fold(
                onSuccess = { SessionSaveResult.Saved },
                onFailure = { SessionSaveResult.Failed(it.message.orEmpty()) },
            )
        }

    /** 只删除目标平台；删除后如果没有留下任何平台会话，直接清空文件。 */
    suspend fun remove(platform: String): Boolean = withContext(Dispatchers.IO) {
        val existing = readExisting()
        if (!CookieText.isValid(existing)) {
            cookieStore.clear()
            return@withContext true
        }
        val remaining = PlatformSessions.withoutPlatform(existing, platform)
        if (!PlatformSessions.hasCookieLines(remaining)) {
            cookieStore.clear()
            true
        } else {
            cookieStore.saveText(remaining).isSuccess
        }
    }

    private fun readExisting(): String = runCatching {
        val file = cookieStore.cookieFile
        if (file.isFile) file.readText() else ""
    }.getOrDefault("")
}
