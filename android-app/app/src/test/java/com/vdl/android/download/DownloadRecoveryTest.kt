package com.vdl.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRecoveryTest {

    @Test
    fun loginFailuresRouteToTheMatchingPlatformSetup() {
        assertEquals(
            DownloadRecovery.SETUP_YOUTUBE,
            DownloadRecoveryRouter.route(FailureKind.LOGIN, "YouTube"),
        )
        assertEquals(
            DownloadRecovery.SIGN_IN_INSTAGRAM,
            DownloadRecoveryRouter.route(FailureKind.LOGIN, "Instagram"),
        )
        assertEquals(
            DownloadRecovery.SIGN_IN_X,
            DownloadRecoveryRouter.route(FailureKind.LOGIN, "X"),
        )
        assertEquals(
            DownloadRecovery.OPEN_PLATFORM_SETTINGS,
            DownloadRecoveryRouter.route(FailureKind.LOGIN, null),
        )
    }

    @Test
    fun timeoutAndRemovedVideosDoNotOpenAccountSetup() {
        assertEquals(
            DownloadRecovery.RETRY,
            DownloadRecoveryRouter.route(FailureKind.NETWORK, "YouTube"),
        )
        assertEquals(
            DownloadRecovery.SOURCE_UNAVAILABLE,
            DownloadRecoveryRouter.route(FailureKind.UNAVAILABLE, "Instagram"),
        )
        assertEquals(
            DownloadRecovery.NONE,
            DownloadRecoveryRouter.route(FailureKind.OTHER, "X"),
        )
    }

    @Test
    fun audienceRestrictionRoutesToInstagramSignInWithoutGenericRetry() {
        assertEquals(
            DownloadRecovery.SIGN_IN_INSTAGRAM,
            DownloadRecoveryRouter.route(FailureKind.AUDIENCE, "Instagram"),
        )
        assertFalse(DownloadRecoveryRouter.retryable(FailureKind.AUDIENCE))
    }

    @Test
    fun onlyRecoverableFailuresShowRetry() {
        assertFalse(DownloadRecoveryRouter.retryable(FailureKind.LOGIN))
        assertFalse(DownloadRecoveryRouter.retryable(FailureKind.UNAVAILABLE))
        assertTrue(DownloadRecoveryRouter.retryable(FailureKind.NETWORK))
        assertTrue(DownloadRecoveryRouter.retryable(FailureKind.RATE_LIMIT))
        assertTrue(DownloadRecoveryRouter.retryable(FailureKind.OTHER))
    }

    @Test
    fun platformComesFromTheFailedLinkItself() {
        assertEquals(
            "YouTube",
            DownloadRecoveryRouter.platformOfLink("https://www.youtube.com/shorts/hOMYrhDgxFA"),
        )
        assertEquals(
            "Instagram",
            DownloadRecoveryRouter.platformOfLink("https://www.instagram.com/reel/ABC12345/"),
        )
        assertEquals(
            "X",
            DownloadRecoveryRouter.platformOfLink("https://x.com/user/status/2118713550227288404"),
        )
        assertEquals(null, DownloadRecoveryRouter.platformOfLink("https://example.com/video"))
        assertEquals(null, DownloadRecoveryRouter.platformOfLink(null))
    }

    @Test
    fun retryIsOfferedOnlyForTheSameFailedVideoAndPlatform() {
        val url = "https://www.youtube.com/shorts/hOMYrhDgxFA"
        val state = errorState(url, "YouTube")

        assertTrue(RecoveryGate.canOfferRetry(state, url, "YouTube", url))
        assertTrue(RecoveryGate.canOfferRetry(state, url, "youtube", url))
        // 设置页停留期间开始了别的下载：链接已经变化。
        assertFalse(
            RecoveryGate.canOfferRetry(
                state,
                "https://www.youtube.com/shorts/aaaaaaaaaaa",
                "YouTube",
                url,
            ),
        )
        // 迟到的结果来自另一条链接。
        assertFalse(
            RecoveryGate.canOfferRetry(
                state,
                url,
                "YouTube",
                "https://www.youtube.com/shorts/aaaaaaaaaaa",
            ),
        )
        // 保存的是另一个平台。
        assertFalse(RecoveryGate.canOfferRetry(state, url, "Instagram", url))
        // 失败状态已经不存在。
        assertFalse(RecoveryGate.canOfferRetry(null, url, "YouTube", url))
    }

    @Test
    fun retryAfterSetupStartsOnlyOnceAndOnlyForTheCurrentLink() {
        val url = "https://www.youtube.com/shorts/hOMYrhDgxFA"
        val ready = errorState(url, "YouTube").copy(retryAfterSetup = true)

        assertTrue(RecoveryGate.canStartRetry(ready, url, running = false))
        // 第二次点击：下载已经在运行。
        assertFalse(RecoveryGate.canStartRetry(ready, url, running = true))
        // 用户换成了另一条链接。
        assertFalse(
            RecoveryGate.canStartRetry(
                ready,
                "https://www.youtube.com/shorts/aaaaaaaaaaa",
                running = false,
            ),
        )
        // 会话尚未保存完成。
        assertFalse(
            RecoveryGate.canStartRetry(ready.copy(retryAfterSetup = false), url, running = false),
        )
    }

    private fun errorState(url: String, platform: String): DownloadUiState.Error =
        DownloadUiState.Error(
            message = "failed",
            retryable = false,
            platform = platform,
            recovery = DownloadRecovery.SETUP_YOUTUBE,
            failedUrl = url,
        )
}
