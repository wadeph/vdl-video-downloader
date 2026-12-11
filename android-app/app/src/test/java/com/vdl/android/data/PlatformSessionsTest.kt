package com.vdl.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformSessionsTest {

    private val instagram =
        ".instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\tig-session"
    private val youtube =
        "#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1800000000\tSID\tyt-session"
    private val googleYoutube =
        "#HttpOnly_.google.com\tTRUE\t/\tTRUE\t1800000000\t__Secure-1PSID\tyt-google"
    private val x =
        ".x.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\tx-session"
    private val twitter =
        ".twitter.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\tx-twitter"
    private val netflix =
        ".netflix.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\tnot-x"

    @Test
    fun removingYoutubeKeepsInstagramAndX() {
        val remaining = PlatformSessions.withoutPlatform(
            netscape(instagram, youtube, googleYoutube, x, twitter),
            CookieText.PLATFORM_YOUTUBE,
        )

        assertFalse(remaining.contains("\tSID\t"))
        assertFalse(remaining.contains("\t__Secure-1PSID\t"))
        assertTrue(remaining.contains("\tsessionid\tig-session"))
        assertTrue(remaining.contains("\tauth_token\tx-session"))
        assertTrue(remaining.contains("\tauth_token\tx-twitter"))
        assertEquals(
            setOf(CookieText.PLATFORM_INSTAGRAM, CookieText.PLATFORM_X),
            CookieText.connectedPlatforms(remaining),
        )
    }

    @Test
    fun removingInstagramKeepsYoutubeAndX() {
        val remaining = PlatformSessions.withoutPlatform(
            netscape(instagram, youtube, x),
            CookieText.PLATFORM_INSTAGRAM,
        )

        assertFalse(remaining.contains("sessionid"))
        assertTrue(remaining.contains("\tSID\tyt-session"))
        assertTrue(remaining.contains("\tauth_token\tx-session"))
    }

    @Test
    fun removingTheLastPlatformLeavesNoCookieLines() {
        val remaining = PlatformSessions.withoutPlatform(
            netscape(instagram),
            CookieText.PLATFORM_INSTAGRAM,
        )

        assertTrue(remaining.startsWith("# Netscape HTTP Cookie File"))
        assertFalse(PlatformSessions.hasCookieLines(remaining))
    }

    @Test
    fun replacingInstagramSessionDropsStaleSessionIdsButKeepsOtherCookies() {
        val existing = netscape(
            ".instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\told",
            "www.instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\tstale",
            ".instagram.com\tTRUE\t/\tTRUE\t1800000000\tcsrftoken\tkeep",
            ".x.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\tkeep-x",
        )

        val cleaned = PlatformSessions.withoutSessionCookies(
            existing,
            CookieText.PLATFORM_INSTAGRAM,
        )
        assertFalse(cleaned.contains("\tsessionid\t"))
        assertTrue(cleaned.contains("\tcsrftoken\tkeep"))
        assertTrue(cleaned.contains("\tauth_token\tkeep-x"))

        val incoming = netscape(
            ".instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\tnew",
        )
        val merged = CookieText.mergeNetscape(cleaned, incoming)
        assertEquals(1, merged.lineSequence().count { it.contains("\tsessionid\t") })
        assertTrue(merged.contains("\tsessionid\tnew"))
    }

    @Test
    fun replacingXSessionDropsOldAuthTokens() {
        val existing = netscape(
            ".x.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\told",
            ".twitter.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\tstale",
            ".instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\tig",
        )

        val cleaned = PlatformSessions.withoutSessionCookies(existing, CookieText.PLATFORM_X)
        assertFalse(cleaned.contains("\tauth_token\t"))
        assertTrue(cleaned.contains("\tsessionid\tig"))
    }

    @Test
    fun filteringForOnePlatformDropsTheOthers() {
        val filtered = PlatformSessions.filterForPlatform(
            netscape(instagram, youtube, x),
            CookieText.PLATFORM_YOUTUBE,
        )

        assertTrue(filtered.contains("\tSID\tyt-session"))
        assertFalse(filtered.contains("sessionid"))
        assertFalse(filtered.contains("auth_token"))
        assertTrue(PlatformSessions.hasCookieLines(filtered))
    }

    @Test
    fun xFilteringKeepsBothDomains() {
        val filtered = PlatformSessions.filterForPlatform(
            netscape(instagram, x, twitter),
            CookieText.PLATFORM_X,
        )

        assertTrue(filtered.contains(".x.com"))
        assertTrue(filtered.contains(".twitter.com"))
        assertFalse(filtered.contains("sessionid"))
    }

    @Test
    fun unknownDomainsArePreservedWhenRemovingAPlatform() {
        val remaining = PlatformSessions.withoutPlatform(
            netscape(instagram, netflix),
            CookieText.PLATFORM_YOUTUBE,
        )

        assertTrue(remaining.contains(".netflix.com"))
        assertTrue(remaining.contains("sessionid"))
    }

    @Test
    fun domainMatchingDoesNotTreatNetflixAsX() {
        assertNull(CookieText.platformOfDomain("netflix.com"))
        assertNull(CookieText.platformOfDomain(".netflix.com"))
        assertEquals(CookieText.PLATFORM_X, CookieText.platformOfDomain("x.com"))
        assertEquals(CookieText.PLATFORM_X, CookieText.platformOfDomain(".x.com"))
        assertEquals(CookieText.PLATFORM_X, CookieText.platformOfDomain("api.twitter.com"))
        assertEquals(CookieText.PLATFORM_YOUTUBE, CookieText.platformOfDomain(".youtube.com"))
        assertEquals(CookieText.PLATFORM_YOUTUBE, CookieText.platformOfDomain(".google.com"))
        assertEquals(
            CookieText.PLATFORM_INSTAGRAM,
            CookieText.platformOfDomain("www.instagram.com"),
        )
    }

    @Test
    fun unrelatedAuthTokenIsNotReportedAsAnXSession() {
        assertTrue(CookieText.connectedPlatforms(netscape(netflix)).isEmpty())
    }

    private fun netscape(vararg lines: String): String = buildString {
        appendLine("# Netscape HTTP Cookie File")
        lines.forEach { appendLine(it) }
    }
}
