package com.vdl.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadFailureClassifierTest {

    @Test
    fun invalidTwitterCookiesAreTreatedAsLoginFailure() {
        val raw = "ERROR: [twitter] 2118713550227288404: Error(s) while querying API: " +
            "Could not authenticate you"
        assertEquals(FailureKind.LOGIN, DownloadFailureClassifier.classify(raw))
    }

    @Test
    fun http403IsNotReportedAsNetworkFailure() {
        val raw = "ERROR: [twitter] 123: Unable to download JSON metadata: " +
            "HTTP Error 403: Forbidden"
        assertEquals(FailureKind.LOGIN, DownloadFailureClassifier.classify(raw))
    }

    @Test
    fun http404IsUnavailableRatherThanNetwork() {
        val raw = "ERROR: Unable to download webpage: HTTP Error 404: Not Found"
        assertEquals(FailureKind.UNAVAILABLE, DownloadFailureClassifier.classify(raw))
    }

    @Test
    fun socketErrorsStayNetworkFailures() {
        assertEquals(
            FailureKind.NETWORK,
            DownloadFailureClassifier.classify(
                "ERROR: unable to download video data: <urlopen error [Errno 104] " +
                    "Connection reset by peer>",
            ),
        )
        assertEquals(
            FailureKind.NETWORK,
            DownloadFailureClassifier.classify("ERROR: The read operation timed out"),
        )
    }

    @Test
    fun instagramAudienceRestrictionIsClassifiedAsAudience() {
        val raw = "ERROR: [Instagram] DgqD3EZP_eO: This content isn't available to everyone: " +
            "It can't be seen by certain audiences."
        assertEquals(FailureKind.AUDIENCE, DownloadFailureClassifier.classify(raw))
        assertNull(
            DownloadFailureClassifier.nextPlan(
                RequestPlan(useCookies = true, forceIpv4 = false),
                raw,
            ),
        )
    }

    @Test
    fun rateLimitTakesPrecedence() {
        assertEquals(
            FailureKind.RATE_LIMIT,
            DownloadFailureClassifier.classify("ERROR: HTTP Error 429: Too Many Requests"),
        )
    }

    @Test
    fun unsupportedAndFfmpegFailuresAreClassified() {
        assertEquals(
            FailureKind.UNSUPPORTED,
            DownloadFailureClassifier.classify("ERROR: Unsupported URL: https://example.com/x"),
        )
        assertEquals(
            FailureKind.FFMPEG,
            DownloadFailureClassifier.classify(
                "ERROR: You have requested merging of multiple formats but ffmpeg is not installed",
            ),
        )
    }

    @Test
    fun messageStripsAnsiAndErrorPrefix() {
        val raw = "\u001B[31mERROR:\u001B[0m  something   failed\n"
        assertEquals("something failed", DownloadFailureClassifier.message(raw))
        assertEquals(FailureKind.OTHER, DownloadFailureClassifier.classify(raw))
    }

    @Test
    fun authFailureRetriesWithoutCookiesFirst() {
        val plan = RequestPlan(useCookies = true, forceIpv4 = false)
        assertEquals(
            RequestPlan(useCookies = false, forceIpv4 = false),
            DownloadFailureClassifier.nextPlan(plan, "Could not authenticate you"),
        )
        assertNull(
            DownloadFailureClassifier.nextPlan(
                RequestPlan(useCookies = false, forceIpv4 = false),
                "Could not authenticate you",
            ),
        )
    }

    @Test
    fun genericDownloadErrorsAreNotBlamedOnTheNetwork() {
        assertEquals(
            FailureKind.OTHER,
            DownloadFailureClassifier.classify(
                "ERROR: unable to download video data: HTTP Error 400: Bad Request",
            ),
        )
    }

    @Test
    fun networkFailureRetriesWithIpv4ThenAnonymously() {
        val plan = RequestPlan(useCookies = true, forceIpv4 = false)
        assertEquals(
            RequestPlan(useCookies = true, forceIpv4 = true),
            DownloadFailureClassifier.nextPlan(plan, "The read operation timed out"),
        )
        val ipv4 = RequestPlan(useCookies = true, forceIpv4 = true)
        assertEquals(
            RequestPlan(useCookies = false, forceIpv4 = true),
            DownloadFailureClassifier.nextPlan(ipv4, "The read operation timed out"),
        )
        assertNull(
            DownloadFailureClassifier.nextPlan(
                RequestPlan(useCookies = false, forceIpv4 = true),
                "The read operation timed out",
            ),
        )
    }

    @Test
    fun otherFailuresAreNotRetried() {
        val plan = RequestPlan(useCookies = true, forceIpv4 = false)
        assertNull(DownloadFailureClassifier.nextPlan(plan, "Video unavailable"))
        assertTrue(DownloadFailureClassifier.message(null).isEmpty())
    }
}
