package com.vdl.android.ui

import java.net.URI
import java.util.Locale

/**
 * Google / Apple 禁止在嵌入式 WebView 中完成 OAuth 登录。
 * 命中这些地址时直接提示改用密码或粘贴 Cookie，避免用户停留在空白页。
 */
internal object OAuthLinkPolicy {

    fun isBlockedInWebView(platformKey: String, url: String?): Boolean {
        if (platformKey != X_PLATFORM_KEY || url.isNullOrBlank()) return false
        val host = runCatching { URI(url).host }.getOrNull()
            ?.lowercase(Locale.ROOT)
            ?: return false
        return host == "accounts.google.com" ||
            host.endsWith(".accounts.google.com") ||
            host == "appleid.apple.com" ||
            host.endsWith(".appleid.apple.com")
    }

    private const val X_PLATFORM_KEY = "x"
}
