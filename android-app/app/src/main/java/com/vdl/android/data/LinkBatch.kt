package com.vdl.android.data

import java.util.Locale

/** 一次批量输入中解析出的结果：有效链接、无法识别的链接、输入内部重复数。 */
data class BatchLinkParse(
    val links: List<ParsedLink> = emptyList(),
    val errors: List<LinkError> = emptyList(),
    val duplicates: Int = 0,
)

/** 加入下载队列前的预览：已剔除队列中已有的链接。 */
data class BatchPreview(
    val links: List<ParsedLink> = emptyList(),
    val duplicates: Int = 0,
    val unsupported: Int = 0,
    val errors: List<LinkError> = emptyList(),
) {
    val isEmpty: Boolean get() = links.isEmpty() && duplicates == 0 && unsupported == 0
}

fun LinkKind.platformName(): String = when (this) {
    LinkKind.YOUTUBE_SHORT, LinkKind.YOUTUBE_VIDEO -> "YouTube"
    LinkKind.INSTAGRAM_REEL, LinkKind.INSTAGRAM_POST, LinkKind.INSTAGRAM_IGTV -> "Instagram"
    LinkKind.X_VIDEO -> "X"
}

fun ParsedLink.queueKey(): String =
    queueKey(kind.platformName(), videoId)

internal fun queueKey(platform: String, videoId: String): String =
    "${platform.trim().lowercase(Locale.ROOT)}:${videoId.trim()}"

private val BATCH_SEPARATORS = Regex("[\\s,，;；]+")
private val URL_TOKEN = Regex(
    "^(?:https?://)?[A-Za-z0-9][A-Za-z0-9._~:/?#@!$&'()*+=%-]*\\.[A-Za-z]{2,}(?::\\d+)?(?:[/?#].*)?$",
    RegexOption.IGNORE_CASE,
)
private val BATCH_TRAILING = charArrayOf(
    '.', ',', ';', ':', '!', '?', '，', '。', '；', '、', ')', ']', '}',
)

/**
 * 批量解析粘贴或分享的文本：按空白/逗号/分号拆分，只把“看起来像链接”的片段交给
 * [LinkParser.parse]，因此正文中的普通单词不会冒充“不支持的链接”。
 */
fun LinkParser.parseBatch(raw: String): BatchLinkParse {
    val links = mutableListOf<ParsedLink>()
    val errors = mutableListOf<LinkError>()
    val seen = mutableSetOf<String>()
    var duplicates = 0

    raw.split(BATCH_SEPARATORS).forEach { token ->
        val candidate = batchCandidate(token) ?: return@forEach
        when (val result = parse(candidate)) {
            is LinkResult.Valid -> {
                if (seen.add(result.link.queueKey())) {
                    links += result.link
                } else {
                    duplicates += 1
                }
            }

            is LinkResult.Invalid -> errors += result.error
        }
    }
    return BatchLinkParse(links = links, errors = errors, duplicates = duplicates)
}

internal fun buildBatchPreview(parsed: BatchLinkParse, queuedKeys: Set<String>): BatchPreview {
    val fresh = parsed.links.filterNot { it.queueKey() in queuedKeys }
    return BatchPreview(
        links = fresh,
        duplicates = parsed.duplicates + (parsed.links.size - fresh.size),
        unsupported = parsed.errors.size,
        errors = parsed.errors,
    )
}

private fun batchCandidate(token: String): String? {
    val cleaned = token.trim('<', '>', '"', '\'').trimEnd(*BATCH_TRAILING)
    if (cleaned.isBlank()) return null

    // 分享文案可能紧贴链接（如中文正文后直接跟 https://…），从第一个协议开始截取。
    val schemeIndex = listOf("http://", "https://")
        .map { cleaned.indexOf(it, ignoreCase = true) }
        .filter { it >= 0 }
        .minOrNull()
    val candidate = if (schemeIndex != null) cleaned.substring(schemeIndex) else cleaned
    val trimmed = candidate.trimEnd(*BATCH_TRAILING)
    return trimmed.takeIf(::looksLikeLink)
}

private fun looksLikeLink(value: String): Boolean =
    value.startsWith("http://", ignoreCase = true) ||
        value.startsWith("https://", ignoreCase = true) ||
        value.startsWith("//") ||
        URL_TOKEN.matches(value)
