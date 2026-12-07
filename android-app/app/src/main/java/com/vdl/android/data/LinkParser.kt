package com.vdl.android.data

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/** 链接指向的视频类型，界面据此显示本地化名称。 */
enum class LinkKind {
    YOUTUBE_SHORT,
    YOUTUBE_VIDEO,
    INSTAGRAM_REEL,
    INSTAGRAM_POST,
    INSTAGRAM_IGTV,
    X_VIDEO,
}

/** 可本地化的链接校验错误。 */
enum class LinkError {
    EMPTY_SHARE,
    NO_SHARED_LINK,
    EMPTY_INPUT,
    MULTIPLE_LINKS,
    INVALID_URL,
    SHORT_LINK,
    UNSUPPORTED_PLATFORM,
    PLAYLIST_UNSUPPORTED,
    YOUTUBE_ID_MISSING,
    YOUTUBE_ID_INVALID,
    INSTAGRAM_UNRECOGNIZED,
    INSTAGRAM_SHARE_LINK,
    INSTAGRAM_STORIES,
    INSTAGRAM_MISSING_CODE,
    INSTAGRAM_NOT_SINGLE_VIDEO,
    INSTAGRAM_CODE_INVALID,
    X_UNRECOGNIZED,
    X_USERNAME_INVALID,
    X_STATUS_ID_INVALID,
}

/** 解析后的可下载链接。 */
data class ParsedLink(
    val url: String,
    val videoId: String,
    val kind: LinkKind,
)

/** 平台展示名，同时用于失败恢复路由与平台会话存储。 */
fun LinkKind.platformName(): String = when (this) {
    LinkKind.YOUTUBE_SHORT, LinkKind.YOUTUBE_VIDEO -> CookieText.PLATFORM_YOUTUBE
    LinkKind.INSTAGRAM_REEL, LinkKind.INSTAGRAM_POST, LinkKind.INSTAGRAM_IGTV ->
        CookieText.PLATFORM_INSTAGRAM
    LinkKind.X_VIDEO -> CookieText.PLATFORM_X
}

sealed interface LinkResult {
    data class Valid(val link: ParsedLink) : LinkResult
    data class Invalid(val error: LinkError) : LinkResult
}

/**
 * 负责识别 YouTube Shorts 与 Instagram Reel/帖子链接。
 * 与 Python 版本保持相同的规范：补协议、校验 ID、去掉多余查询参数。
 */
object LinkParser {

    private val youtubeId = Regex("^[A-Za-z0-9_-]{11}$")
    private val instagramCode = Regex("^[A-Za-z0-9_-]{5,}$")
    private val xStatusId = Regex("^[0-9]{5,25}$")
    private val xUsername = Regex("^[A-Za-z0-9_]{1,15}$")
    private val sharedUrl = Regex(
        "(?<![A-Za-z0-9_.-])(?:https?://)?(?:www\\.)?" +
            "(?:instagram\\.com|instagr\\.am|youtube\\.com|youtu\\.be|" +
            "x\\.com|twitter\\.com|t\\.co)" +
            "[^\\s<>\"']*",
        RegexOption.IGNORE_CASE,
    )
    private val reservedInstagramPaths = setOf(
        "audio", "explore", "trending", "saved", "liked", "direct",
    )
    private val trailingPunctuation = charArrayOf('.', ',', ';', '，', '。', '；', '、')
    private val sharedTrailingPunctuation = charArrayOf(
        '.', ',', ';', ':', '!', '?', '，', '。', '；', '、', ')', ']', '}',
    )

    /**
     * 从分享文本中提取链接。平台分享时常会附带标题或正文，因此先尝试整段解析，
     * 再在文本中查找受支持的平台链接。
     */
    fun extractShared(raw: String): LinkResult {
        val text = raw.trim()
        if (text.isBlank()) return LinkResult.Invalid(LinkError.EMPTY_SHARE)

        val direct = parse(text)
        if (direct is LinkResult.Valid) return direct

        var firstInvalid: LinkResult.Invalid? = null
        sharedUrl.findAll(text).forEach { match ->
            val candidate = match.value.trimEnd(*sharedTrailingPunctuation)
            when (val parsed = parse(candidate)) {
                is LinkResult.Valid -> return parsed
                is LinkResult.Invalid -> if (firstInvalid == null) firstInvalid = parsed
            }
        }
        return firstInvalid ?: LinkResult.Invalid(LinkError.NO_SHARED_LINK)
    }

    fun parse(raw: String): LinkResult {
        val cleaned = raw.trim()
            .trim('<', '>', '"', '\'')
            .trimEnd(*trailingPunctuation)

        if (cleaned.isBlank()) {
            return LinkResult.Invalid(LinkError.EMPTY_INPUT)
        }
        if (cleaned.any { it.isWhitespace() }) {
            return LinkResult.Invalid(LinkError.MULTIPLE_LINKS)
        }

        val normalized = when {
            cleaned.startsWith("http://", ignoreCase = true) ||
                cleaned.startsWith("https://", ignoreCase = true) -> cleaned
            cleaned.startsWith("//") -> "https:$cleaned"
            else -> "https://${cleaned.trimStart('/')}"
        }

        val uri = try {
            URI(normalized)
        } catch (e: Exception) {
            return LinkResult.Invalid(LinkError.INVALID_URL)
        }

        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) {
            return LinkResult.Invalid(LinkError.INVALID_URL)
        }
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')
            ?: return LinkResult.Invalid(LinkError.INVALID_URL)
        if (!host.contains('.')) {
            return LinkResult.Invalid(LinkError.INVALID_URL)
        }

        if (host == "t.co") {
            return LinkResult.Invalid(LinkError.SHORT_LINK)
        }

        return when {
            isYouTubeHost(host) -> parseYouTube(uri, host)
            isInstagramHost(host) -> parseInstagram(uri)
            isXHost(host) -> parseX(uri)
            else -> LinkResult.Invalid(LinkError.UNSUPPORTED_PLATFORM)
        }
    }

    private fun isYouTubeHost(host: String): Boolean =
        host == "youtu.be" ||
            host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")

    private fun isInstagramHost(host: String): Boolean =
        host == "instagram.com" ||
            host.endsWith(".instagram.com") ||
            host == "instagr.am" ||
            host.endsWith(".instagr.am")

    private fun isXHost(host: String): Boolean =
        host == "x.com" ||
            host.endsWith(".x.com") ||
            host == "twitter.com" ||
            host.endsWith(".twitter.com")

    private fun parseYouTube(uri: URI, host: String): LinkResult {
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        var videoId = ""
        var isShort = false

        when {
            host == "youtu.be" -> videoId = segments.firstOrNull().orEmpty()
            segments.firstOrNull()?.equals("shorts", ignoreCase = true) == true -> {
                videoId = segments.getOrNull(1).orEmpty()
                isShort = true
            }
            segments.firstOrNull()?.equals("watch", ignoreCase = true) == true -> {
                videoId = queryParameter(uri.rawQuery, "v")
            }
            segments.firstOrNull()?.lowercase(Locale.ROOT) in setOf("embed", "live", "v") -> {
                videoId = segments.getOrNull(1).orEmpty()
            }
            segments.firstOrNull()?.equals("playlist", ignoreCase = true) == true -> {
                return LinkResult.Invalid(LinkError.PLAYLIST_UNSUPPORTED)
            }
        }

        if (videoId.isBlank()) {
            return LinkResult.Invalid(LinkError.YOUTUBE_ID_MISSING)
        }
        if (!youtubeId.matches(videoId)) {
            return LinkResult.Invalid(LinkError.YOUTUBE_ID_INVALID)
        }

        val url = if (isShort) {
            "https://www.youtube.com/shorts/$videoId"
        } else {
            "https://www.youtube.com/watch?v=$videoId"
        }
        val kind = if (isShort) LinkKind.YOUTUBE_SHORT else LinkKind.YOUTUBE_VIDEO
        return LinkResult.Valid(ParsedLink(url, videoId, kind))
    }

    private fun parseInstagram(uri: URI): LinkResult {
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val head = segments.firstOrNull()?.lowercase(Locale.ROOT)
            ?: return LinkResult.Invalid(LinkError.INSTAGRAM_UNRECOGNIZED)

        if (head == "share") {
            return LinkResult.Invalid(LinkError.INSTAGRAM_SHARE_LINK)
        }
        if (head == "stories") {
            return LinkResult.Invalid(LinkError.INSTAGRAM_STORIES)
        }

        val kind = when (head) {
            "reel", "reels" -> LinkKind.INSTAGRAM_REEL
            "p" -> LinkKind.INSTAGRAM_POST
            "tv" -> LinkKind.INSTAGRAM_IGTV
            else -> return LinkResult.Invalid(LinkError.INSTAGRAM_UNRECOGNIZED)
        }

        val code = segments.getOrNull(1)
            ?: return LinkResult.Invalid(LinkError.INSTAGRAM_MISSING_CODE)
        if (code.lowercase(Locale.ROOT) in reservedInstagramPaths) {
            return LinkResult.Invalid(LinkError.INSTAGRAM_NOT_SINGLE_VIDEO)
        }
        if (!instagramCode.matches(code)) {
            return LinkResult.Invalid(LinkError.INSTAGRAM_CODE_INVALID)
        }

        val canonicalHead = if (head == "reels") "reel" else head
        return LinkResult.Valid(
            ParsedLink(
                url = "https://www.instagram.com/$canonicalHead/$code/",
                videoId = code,
                kind = kind,
            ),
        )
    }

    private fun parseX(uri: URI): LinkResult {
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        var username = ""
        var statusId = ""

        when {
            segments.size >= 3 &&
                segments[1].equals("status", ignoreCase = true) &&
                !segments[0].equals("i", ignoreCase = true) -> {
                username = segments[0]
                statusId = segments[2]
            }
            segments.size >= 4 &&
                segments[0].equals("i", ignoreCase = true) &&
                segments[1].equals("web", ignoreCase = true) &&
                segments[2].equals("status", ignoreCase = true) -> {
                statusId = segments[3]
            }
            segments.size >= 3 &&
                segments[0].equals("i", ignoreCase = true) &&
                segments[1].equals("status", ignoreCase = true) -> {
                statusId = segments[2]
            }
            else -> return LinkResult.Invalid(LinkError.X_UNRECOGNIZED)
        }

        if (username.isNotBlank() && !xUsername.matches(username)) {
            return LinkResult.Invalid(LinkError.X_USERNAME_INVALID)
        }
        if (!xStatusId.matches(statusId)) {
            return LinkResult.Invalid(LinkError.X_STATUS_ID_INVALID)
        }

        val canonical = if (username.isNotBlank()) {
            "https://x.com/$username/status/$statusId"
        } else {
            "https://x.com/i/web/status/$statusId"
        }
        return LinkResult.Valid(ParsedLink(canonical, statusId, LinkKind.X_VIDEO))
    }

    private fun queryParameter(rawQuery: String?, key: String): String {
        if (rawQuery.isNullOrBlank()) return ""
        val value = rawQuery.split('&')
            .firstOrNull { it.substringBefore('=') == key }
            ?.substringAfter('=', "")
            ?: return ""
        return try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (e: Exception) {
            value
        }
    }
}
