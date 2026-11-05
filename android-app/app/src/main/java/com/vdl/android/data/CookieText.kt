package com.vdl.android.data

/** Netscape cookies.txt 的轻量校验与 WebView Cookie 转换，纯函数便于单元测试。 */
object CookieText {

    private const val EXPIRY = 2147483647L
    private const val INSTAGRAM_DOMAIN = ".instagram.com"

    fun isValid(text: String): Boolean {
        if (text.isBlank()) return false
        if (text.contains("# Netscape HTTP Cookie File")) return true
        return text.lineSequence().any { line ->
            line.isNotBlank() &&
                !line.startsWith("#") &&
                line.split('\t').size >= 6
        }
    }

    /** 去掉导出工具可能带上的 BOM，并统一换行符，避免 yt-dlp 拒绝整个 Cookie 文件。 */
    fun normalize(text: String): String =
        text.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

    fun hasInstagramSession(cookieHeader: String): Boolean =
        cookieHeader.split(';').any { part ->
            val cookie = part.trim()
            cookie.substringBefore('=').trim() == "sessionid" &&
                cookie.substringAfter('=', "").isNotBlank()
        }

    /** 合并多个 URL 的 Cookie 头（同名 Cookie 以先出现的为准），避免遗漏 API 域下的会话。 */
    fun mergeCookieHeaders(headers: List<String>): String {
        val merged = LinkedHashMap<String, String>()
        headers.forEach { header ->
            header.split(';').forEach { raw ->
                val part = raw.trim()
                val separator = part.indexOf('=')
                if (separator <= 0) return@forEach
                val name = part.substring(0, separator).trim()
                val value = part.substring(separator + 1).trim()
                if (name.isEmpty() || value.isEmpty()) return@forEach
                if (value.any { it == '\t' || it == '\r' || it == '\n' }) return@forEach
                if (name !in merged) merged[name] = part
            }
        }
        return merged.values.joinToString("; ")
    }

    /** 从 Netscape cookies.txt 中识别已登录的平台，供设置页分别展示状态。 */
    fun connectedPlatforms(netscape: String): Set<String> {
        val platforms = mutableSetOf<String>()
        netscape.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("#HttpOnly_")
            if (line.isBlank() || line.startsWith("#")) return@forEach
            val parts = line.split('\t')
            if (parts.size < 7) return@forEach
            val domain = parts[0].lowercase()
            val name = parts[5]
            val value = parts[6]
            if (value.isBlank()) return@forEach
            when {
                domain.contains("instagram") && name == "sessionid" ->
                    platforms += PLATFORM_INSTAGRAM
                (domain.contains("youtube") || domain.contains("google")) &&
                    name in YOUTUBE_SESSION_NAMES ->
                    platforms += PLATFORM_YOUTUBE
                (domain.contains("x.com") || domain.contains("twitter")) &&
                    name == "auth_token" ->
                    platforms += PLATFORM_X
            }
        }
        return platforms
    }

    /** 把 WebView CookieManager 返回的 "a=b; c=d" 转成 Netscape 文件内容。 */
    fun toNetscape(cookieHeader: String, domain: String = INSTAGRAM_DOMAIN): String {
        val lines = mutableListOf("# Netscape HTTP Cookie File")
        cookieHeader.split(';').forEach { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@forEach
            val name = part.substring(0, separator).trim()
            val value = part.substring(separator + 1).trim()
            if (name.isEmpty() || value.any { it == '\t' || it == '\r' || it == '\n' }) {
                return@forEach
            }
            lines += "$domain\tTRUE\t/\tTRUE\t$EXPIRY\t$name\t$value"
        }
        return lines.joinToString("\n") + "\n"
    }

    const val PLATFORM_INSTAGRAM = "Instagram"
    const val PLATFORM_YOUTUBE = "YouTube"
    const val PLATFORM_X = "X"

    private val YOUTUBE_SESSION_NAMES = setOf(
        "SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO",
    )
}

