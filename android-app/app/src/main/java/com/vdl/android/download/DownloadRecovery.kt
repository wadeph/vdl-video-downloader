package com.vdl.android.download

import com.vdl.android.data.CookieText
import com.vdl.android.data.LinkKind
import com.vdl.android.data.LinkParser
import com.vdl.android.data.LinkResult
import com.vdl.android.data.platformName

/**
 * 下载失败卡片上的主操作。界面只负责展示，路由由 [DownloadRecoveryRouter] 统一决定，
 * 便于单元测试，也避免把“需要登录”误送进 VDL 账号设置。
 */
enum class DownloadRecovery {
    /** 没有额外操作，只展示错误信息。 */
    NONE,

    /** 网络类失败：直接重试同一个链接。 */
    RETRY,

    /** YouTube 需要用户粘贴或导入会话；Google 禁止 WebView 登录。 */
    SETUP_YOUTUBE,

    SIGN_IN_INSTAGRAM,
    SIGN_IN_X,

    /** 平台未知的鉴权失败：打开平台连接页，让用户自行选择。 */
    OPEN_PLATFORM_SETTINGS,

    /** 视频已删除/私密：重试没有意义，只解释原因。 */
    SOURCE_UNAVAILABLE,
}

internal object DownloadRecoveryRouter {

    /** 失败类型 + 失败链接的平台 -> 界面主操作。 */
    fun route(kind: FailureKind, platform: String?): DownloadRecovery = when (kind) {
        FailureKind.LOGIN, FailureKind.AUDIENCE -> when (platform) {
            CookieText.PLATFORM_YOUTUBE -> DownloadRecovery.SETUP_YOUTUBE
            CookieText.PLATFORM_INSTAGRAM -> DownloadRecovery.SIGN_IN_INSTAGRAM
            CookieText.PLATFORM_X -> DownloadRecovery.SIGN_IN_X
            else -> DownloadRecovery.OPEN_PLATFORM_SETTINGS
        }

        FailureKind.NETWORK -> DownloadRecovery.RETRY
        FailureKind.UNAVAILABLE -> DownloadRecovery.SOURCE_UNAVAILABLE
        else -> DownloadRecovery.NONE
    }

    /** 鉴权/受众限制要先补会话，源不可用则不应鼓励重试。 */
    fun retryable(kind: FailureKind): Boolean =
        kind != FailureKind.LOGIN &&
            kind != FailureKind.AUDIENCE &&
            kind != FailureKind.UNAVAILABLE

    /** 从失败链接本身识别平台，不依赖 yt-dlp 是否已经返回元数据。 */
    fun platformOfLink(url: String?): String? = when (val result = LinkParser.parse(url.orEmpty())) {
        is LinkResult.Valid -> result.link.kind.platformName()
        is LinkResult.Invalid -> null
    }
}

/**
 * 从“设置会话”返回后的安全检查。
 *
 * 设置页可能停留很久，期间用户可能已经取消了这条下载或开始了另一条下载；
 * 只有失败项、平台、请求链接三者都与当前状态一致时才允许提示/执行重试。
 */
internal object RecoveryGate {

    fun canOfferRetry(
        state: DownloadUiState.Error?,
        currentUrl: String?,
        platform: String,
        requestUrl: String?,
    ): Boolean {
        if (state == null) return false
        val failedUrl = state.failedUrl ?: return false
        if (state.platform == null || !state.platform.equals(platform, ignoreCase = true)) {
            return false
        }
        if (currentUrl != failedUrl) return false
        if (requestUrl != null && requestUrl != failedUrl) return false
        return state.recovery == DownloadRecovery.SETUP_YOUTUBE ||
            state.recovery == DownloadRecovery.SIGN_IN_INSTAGRAM ||
            state.recovery == DownloadRecovery.SIGN_IN_X
    }

    /** 重试按钮的幂等守卫：下载已经在跑、状态被替换或链接已变化时都不再启动。 */
    fun canStartRetry(
        state: DownloadUiState.Error?,
        currentUrl: String?,
        running: Boolean,
    ): Boolean {
        if (running) return false
        if (state == null || !state.retryAfterSetup) return false
        val failedUrl = state.failedUrl ?: return false
        return failedUrl == currentUrl
    }
}
