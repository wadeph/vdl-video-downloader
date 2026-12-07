package com.vdl.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieTextTest {

    @Test
    fun netscapeHeaderIsValid() {
        assertTrue(
            CookieText.isValid(
                "# Netscape HTTP Cookie File\n" +
                    ".instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\tabc",
            ),
        )
    }

    @Test
    fun tabSeparatedCookieLineIsValid() {
        assertTrue(
            CookieText.isValid(
                ".youtube.com\tTRUE\t/\tTRUE\t1800000000\tSID\tvalue",
            ),
        )
    }

    @Test
    fun jsonExportIsRejected() {
        assertFalse(CookieText.isValid("""[{"domain": ".instagram.com", "name": "sessionid"}]"""))
    }

    @Test
    fun blankFileIsRejected() {
        assertFalse(CookieText.isValid(""))
        assertFalse(CookieText.isValid("   \n  "))
    }

    @Test
    fun instagramSessionIsDetected() {
        assertTrue(CookieText.hasInstagramSession("csrftoken=abc; sessionid=xyz123; mid=mid"))
        assertFalse(CookieText.hasInstagramSession("csrftoken=abc; mid=mid"))
        assertFalse(CookieText.hasInstagramSession("sessionid="))
    }

    @Test
    fun webViewCookiesConvertToNetscape() {
        val text = CookieText.toNetscape(
            "csrftoken=abc; sessionid=xyz=123; mid=",
        )
        assertTrue(text.startsWith("# Netscape HTTP Cookie File"))
        assertTrue(text.contains(".instagram.com\tTRUE\t/\tTRUE\t"))
        assertTrue(text.contains("\tsessionid\txyz=123"))
        assertTrue(CookieText.isValid(text))
    }

    @Test
    fun normalizeStripsBomAndUnifiesLineEndings() {
        assertEquals(
            "# Netscape HTTP Cookie File\n.instagram.com\tTRUE\t/\tTRUE\t1\tsessionid\tabc\n",
            CookieText.normalize("\uFEFF# Netscape HTTP Cookie File\r\n.instagram.com\tTRUE\t/\tTRUE\t1\tsessionid\tabc\r\n"),
        )
    }

    @Test
    fun webViewInstagramSessionRoundTripsThroughNetscape() {
        val text = CookieText.toNetscape("csrftoken=abc; sessionid=xyz123; mid=mid")
        assertEquals(
            setOf(CookieText.PLATFORM_INSTAGRAM),
            CookieText.connectedPlatforms(text),
        )
    }

    @Test
    fun webViewXSessionRoundTripsThroughNetscape() {
        val text = CookieText.toNetscape("auth_token=abc; ct0=csrf", CookieText.X_DOMAINS)
        assertEquals(setOf(CookieText.PLATFORM_X), CookieText.connectedPlatforms(text))
    }

    @Test
    fun mergeOverridesHttpOnlyCookieWithPlainDomainCookie() {
        val existing = "# Netscape HTTP Cookie File\n" +
            "#HttpOnly_.x.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\told\n"
        val incoming = CookieText.toNetscape("auth_token=new; ct0=csrf", CookieText.X_DOMAINS)
        val merged = CookieText.mergeNetscape(existing, incoming)

        assertTrue(merged.contains("\tauth_token\tnew"))
        assertFalse(merged.contains("\tauth_token\told"))
        assertEquals(2, merged.lineSequence().count { it.contains("\tauth_token\t") })
    }

    @Test
    fun cookieHeadersMergeWithoutDuplicateNames() {
        val merged = CookieText.mergeCookieHeaders(
            listOf(
                "csrftoken=abc; sessionid=web-session; mid=mid",
                "sessionid=api-session; ds_user_id=42",
            ),
        )
        assertTrue(merged.contains("sessionid=web-session"))
        assertFalse(merged.contains("api-session"))
        assertTrue(merged.contains("ds_user_id=42"))
        assertTrue(CookieText.hasInstagramSession(merged))
    }

    @Test
    fun connectedPlatformsDetectEachLoginSession() {
        val text = buildString {
            appendLine("# Netscape HTTP Cookie File")
            appendLine(".instagram.com\tTRUE\t/\tTRUE\t1800000000\tsessionid\tabc")
            appendLine("#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1800000000\t__Secure-1PSID\tvalue")
            appendLine(".x.com\tTRUE\t/\tTRUE\t1800000000\tauth_token\tvalue")
        }
        assertEquals(
            setOf(
                CookieText.PLATFORM_INSTAGRAM,
                CookieText.PLATFORM_YOUTUBE,
                CookieText.PLATFORM_X,
            ),
            CookieText.connectedPlatforms(text),
        )
    }

    @Test
    fun cookiesWithoutLoginSessionsAreNotConnected() {
        val text = "# Netscape HTTP Cookie File\n" +
            ".youtube.com\tTRUE\t/\tTRUE\t1800000000\tPREF\tvalue\n"
        assertTrue(CookieText.connectedPlatforms(text).isEmpty())
    }

    @Test
    fun xSessionNeedsAuthTokenAndCsrf() {
        assertTrue(CookieText.hasXSession("auth_token=abc; ct0=csrf123; twid=u=1"))
        assertFalse(CookieText.hasXSession("auth_token=abc; twid=u=1"))
        assertFalse(CookieText.hasXSession("ct0=csrf123"))
    }

    @Test
    fun youtubeSessionIsDetected() {
        assertTrue(CookieText.hasYouTubeSession("PREF=hl=en; SID=secret"))
        assertTrue(CookieText.hasYouTubeSession("LOGIN_INFO=value; VISITOR_INFO1_LIVE=x"))
        assertFalse(CookieText.hasYouTubeSession("PREF=hl=en; VISITOR_INFO1_LIVE=x"))
    }

    @Test
    fun netscapeCanCoverMultipleDomains() {
        val text = CookieText.toNetscape("auth_token=abc; ct0=csrf", CookieText.X_DOMAINS)
        assertTrue(text.contains(".x.com\tTRUE\t/\tTRUE\t"))
        assertTrue(text.contains(".twitter.com\tTRUE\t/\tTRUE\t"))
        assertTrue(text.contains("\tauth_token\tabc"))
    }

    @Test
    fun mergeKeepsOtherPlatformsAndOverridesSameCookie() {
        val existing = CookieText.toNetscape(
            "SID=old; PREF=hl=en",
            listOf(".youtube.com"),
        )
        val incoming = CookieText.toNetscape("SID=new", listOf(".youtube.com"))
        val merged = CookieText.mergeNetscape(existing, incoming)

        assertTrue(merged.contains("\tSID\tnew"))
        assertFalse(merged.contains("\tSID\told"))
        assertTrue(merged.contains("\tPREF\thl=en"))
        assertEquals(1, merged.lineSequence().count { it.contains("\tSID\t") })
    }

    @Test
    fun cookieHeaderIsExtractedFromDevToolsAndCurl() {
        val header = "SID=abc; HSID=def; SSID=ghi"
        assertEquals(header, CookieText.extractCookieHeader("Cookie: $header"))
        assertEquals(
            header,
            CookieText.extractCookieHeader(
                "curl 'https://www.youtube.com/' -H 'Cookie: $header' --compressed",
            ),
        )
        assertEquals(header, CookieText.extractCookieHeader(header))
        assertEquals("", CookieText.extractCookieHeader("   "))
    }

    @Test
    fun platformIsInferredFromCookieHeader() {
        assertEquals(
            CookieText.PLATFORM_X,
            CookieText.platformOf("auth_token=abc; ct0=csrf"),
        )
        assertEquals(
            CookieText.PLATFORM_YOUTUBE,
            CookieText.platformOf("SID=abc; PREF=hl=en"),
        )
        assertEquals(
            CookieText.PLATFORM_INSTAGRAM,
            CookieText.platformOf("sessionid=xyz; csrftoken=abc"),
        )
        assertEquals(null, CookieText.platformOf("PREF=hl=en"))
    }
}
