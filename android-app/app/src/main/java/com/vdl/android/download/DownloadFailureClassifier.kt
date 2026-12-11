package com.vdl.android.download

import java.util.Locale

/** yt-dlp 失败的语义分类：决定提示文案，以及是否值得换一种请求方式重试。 */
internal enum class FailureKind {
    LOGIN,
    /** 内容仅对特定受众开放（年龄限制等），登录能看到它的账号后可重试。 */
    AUDIENCE,
    REGION,
    UNAVAILABLE,
    UNSUPPORTED,
    RATE_LIMIT,
    FFMPEG,
    NETWORK,
    OTHER,
}

/** 一次 yt-dlp 调用的网络选项，失败后可按策略切换。 */
internal data class RequestPlan(
    val useCookies: Boolean,
    val forceIpv4: Boolean,
)

/**
 * 纯逻辑的错误分类与重试策略，便于单元测试。
 *
 * 平台返回 401/403 时 yt-dlp 往往报 “Unable to download ...: HTTP Error 403”，
 * 旧逻辑会把它当成网络故障；实际上这通常说明 Cookie 失效或缺失，匿名请求反而可用。
 */
internal object DownloadFailureClassifier {

    private val ANSI_PATTERN = Regex("\u001B\\[[0-9;]*m")
    private val ERROR_PREFIX = Regex("^ERROR:\\s*", RegexOption.IGNORE_CASE)
    private val WHITESPACE = Regex("\\s+")

    /** 去掉 ANSI 控制符与 “ERROR:” 前缀，压缩空白，便于展示与匹配。 */
    fun message(raw: String?): String = raw.orEmpty()
        .replace(ANSI_PATTERN, "")
        .replace(ERROR_PREFIX, "")
        .replace(WHITESPACE, " ")
        .trim()

    fun classify(raw: String?): FailureKind {
        val text = message(raw).lowercase(Locale.ROOT)
        if (text.isBlank()) return FailureKind.OTHER
        return when {
            AUDIENCE_HINTS.any { it in text } -> FailureKind.AUDIENCE
            LOGIN_HINTS.any { it in text } -> FailureKind.LOGIN
            REGION_HINTS.any { it in text } -> FailureKind.REGION
            UNAVAILABLE_HINTS.any { it in text } -> FailureKind.UNAVAILABLE
            "unsupported url" in text -> FailureKind.UNSUPPORTED
            RATE_LIMIT_HINTS.any { it in text } -> FailureKind.RATE_LIMIT
            "ffmpeg" in text && "not" in text -> FailureKind.FFMPEG
            NETWORK_HINTS.any { it in text } -> FailureKind.NETWORK
            else -> FailureKind.OTHER
        }
    }

    /**
     * 下一次尝试使用的请求方式；返回 null 表示不再重试。
     *
     * - 鉴权类失败：若当前带了 Cookie，则改为匿名再试一次（失效 Cookie 会挡住匿名可用的内容）。
     * - 网络类失败：先强制 IPv4；仍失败且带着 Cookie 时，再退回匿名请求。
     *   X 的 CDN 对部分 Cookie/网络组合会返回连接重置或超时，匿名请求往往可用。
     */
    fun nextPlan(current: RequestPlan, raw: String?): RequestPlan? =
        when (classify(raw)) {
            FailureKind.LOGIN ->
                if (current.useCookies) current.copy(useCookies = false) else null

            FailureKind.NETWORK -> when {
                !current.forceIpv4 -> current.copy(forceIpv4 = true)
                current.useCookies -> current.copy(useCookies = false)
                else -> null
            }

            else -> null
        }

    private val AUDIENCE_HINTS = listOf(
        "available to everyone", "certain audiences", "audience restriction",
    )
    private val LOGIN_HINTS = listOf(
        "sign in", "log in", "login", "cookies", "not a bot", "confirm you",
        "authenticate", "authentication", "private account", "age-restricted",
        "http error 401", "http error 403", "unauthorized", "forbidden",
        "login required", "restricted video", "only available for registered users",
    )
    private val REGION_HINTS = listOf(
        "not available in your country", "geo-restricted", "not available in your region",
    )
    private val UNAVAILABLE_HINTS = listOf(
        "private video", "video unavailable", "requested content is not available",
        "content is not available", "has been removed", "does not exist", "no video",
        "http error 404",
    )
    private val RATE_LIMIT_HINTS = listOf("429", "rate limit", "too many requests")
    private val NETWORK_HINTS = listOf(
        "timed out", "timeout", "network", "connection", "urlopen",
        "getaddrinfo", "name resolution", "certificate verify failed",
        "connection reset", "connection refused", "remote end closed",
        "incomplete read", "read operation timed out",
    )
}
