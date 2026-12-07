package com.vdl.android.data

/** Netscape cookies.txt 的轻量校验、合并与 WebView Cookie 转换，纯函数便于单元测试。 */
object CookieText {

    private const val EXPIRY = 2147483647L
    private const val INSTAGRAM_DOMAIN = ".instagram.com"

    val X_DOMAINS = listOf(".x.com", ".twitter.com")
    val YOUTUBE_DOMAINS = listOf(".youtube.com", ".google.com")

    private val YOUTUBE_SESSION_NAMES = setOf(
        "SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO",
    )

    private val CURL_COOKIE = Regex(
        """(?i)-H\s+(['"])Cookie:\s*([^'"]+)\1""",
    )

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
        parsePairs(cookieHeader)["sessionid"].orEmpty().isNotBlank()

    /** X 的登录态由 auth_token 与 ct0 共同决定，缺一不可。 */
    fun hasXSession(cookieHeader: String): Boolean {
        val cookies = parsePairs(cookieHeader)
        return cookies["auth_token"].orEmpty().isNotBlank() &&
            cookies["ct0"].orEmpty().isNotBlank()
    }

    fun hasYouTubeSession(cookieHeader: String): Boolean {
        val cookies = parsePairs(cookieHeader)
        return YOUTUBE_SESSION_NAMES.any { cookies[it].orEmpty().isNotBlank() }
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
            val platform = platformOfDomain(parts[0]) ?: return@forEach
            val name = parts[5]
            val value = parts[6]
            if (value.isBlank()) return@forEach
            when (platform) {
                PLATFORM_INSTAGRAM -> if (name == "sessionid") platforms += platform
                PLATFORM_YOUTUBE -> if (name in YOUTUBE_SESSION_NAMES) platforms += platform
                PLATFORM_X -> if (name == "auth_token") platforms += platform
            }
        }
        return platforms
    }

    /**
     * 严格按域名判断 Cookie 属于哪个平台。
     * 不能用 contains("x.com")：netflix.com 这类域名会误判。
     */
    fun platformOfDomain(rawDomain: String): String? {
        val domain = rawDomain.lowercase().trim().removePrefix("#httponly_")
        return when {
            domainMatches(domain, "instagram.com") -> PLATFORM_INSTAGRAM
            domainMatches(domain, "youtube.com") || domainMatches(domain, "google.com") ->
                PLATFORM_YOUTUBE
            domainMatches(domain, "x.com") || domainMatches(domain, "twitter.com") -> PLATFORM_X
            else -> null
        }
    }

    private fun domainMatches(domain: String, suffix: String): Boolean =
        domain == suffix || domain.endsWith(".$suffix")

    /** 写入会话时需要覆盖的域名。 */
    fun domainsFor(platform: String): List<String> = when (platform) {
        PLATFORM_X -> X_DOMAINS
        PLATFORM_YOUTUBE -> YOUTUBE_DOMAINS
        else -> listOf(INSTAGRAM_DOMAIN)
    }

    /** 把 WebView CookieManager 返回的 "a=b; c=d" 转成 Netscape 文件内容。 */
    fun toNetscape(cookieHeader: String, domain: String = INSTAGRAM_DOMAIN): String =
        toNetscape(cookieHeader, listOf(domain))

    /**
     * 同一份会话 Cookie 可能被多个域使用（X 的 x.com / twitter.com，
     * YouTube 的 youtube.com / google.com），因此允许一次写入多个域。
     */
    fun toNetscape(cookieHeader: String, domains: List<String>): String {
        val lines = mutableListOf("# Netscape HTTP Cookie File")
        cookieHeader.split(';').forEach { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@forEach
            val name = part.substring(0, separator).trim()
            val value = part.substring(separator + 1).trim()
            if (name.isEmpty() || value.any { it == '\t' || it == '\r' || it == '\n' }) {
                return@forEach
            }
            domains.forEach { domain ->
                lines += "$domain\tTRUE\t/\tTRUE\t$EXPIRY\t$name\t$value"
            }
        }
        return lines.joinToString("\n") + "\n"
    }

    /** 合并两份 Netscape 内容：按“域 + Cookie 名”去重，新内容覆盖旧值。 */
    fun mergeNetscape(existing: String, incoming: String): String {
        val merged = LinkedHashMap<String, String>()
        listOf(existing, incoming).forEach { text ->
            normalize(text).lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val parts = line.split('\t')
                if (parts.size < 7) return@forEach
                val domain = parts[0].lowercase().removePrefix("#httponly_")
                merged["$domain\u0000${parts[5]}"] = line
            }
        }
        return buildString {
            append("# Netscape HTTP Cookie File\n")
            merged.values.forEach { append(it).append('\n') }
        }
    }

    /**
     * 从用户粘贴的内容中提取 Cookie 头，支持三种常见形式：
     * 浏览器 DevTools 的 "Cookie: a=b; c=d"、Copy as cURL、以及纯 "a=b; c=d"。
     */
    fun extractCookieHeader(raw: String): String {
        val text = normalize(raw).trim()
        if (text.isEmpty()) return ""

        CURL_COOKIE.find(text)?.let { match ->
            return match.groupValues[2].trim()
        }
        text.lineSequence()
            .firstOrNull { it.trim().startsWith("Cookie:", ignoreCase = true) }
            ?.let { line ->
                return line.substringAfter(':').trim()
            }
        return text
    }

    /** 根据 Cookie 头判断属于哪个平台，用于选择写入的域。 */
    fun platformOf(cookieHeader: String): String? = when {
        hasXSession(cookieHeader) -> PLATFORM_X
        hasYouTubeSession(cookieHeader) -> PLATFORM_YOUTUBE
        hasInstagramSession(cookieHeader) -> PLATFORM_INSTAGRAM
        else -> null
    }

    private fun parsePairs(cookieHeader: String): Map<String, String> {
        val pairs = LinkedHashMap<String, String>()
        cookieHeader.split(';').forEach { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@forEach
            val name = part.substring(0, separator).trim()
            val value = part.substring(separator + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty() && name !in pairs) {
                pairs[name] = value
            }
        }
        return pairs
    }

    const val PLATFORM_INSTAGRAM = "Instagram"
    const val PLATFORM_YOUTUBE = "YouTube"
    const val PLATFORM_X = "X"
}
