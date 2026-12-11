package com.vdl.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthLinkPolicyTest {

    @Test
    fun googleAndAppleOauthAreBlockedForX() {
        assertTrue(
            OAuthLinkPolicy.isBlockedInWebView(
                "x",
                "https://accounts.google.com/o/oauth2/v2/auth?client_id=abc",
            ),
        )
        assertTrue(
            OAuthLinkPolicy.isBlockedInWebView(
                "x",
                "https://appleid.apple.com/auth/authorize?client_id=abc",
            ),
        )
    }

    @Test
    fun normalXLoginIsNotBlocked() {
        assertFalse(OAuthLinkPolicy.isBlockedInWebView("x", "https://x.com/i/flow/login"))
        assertFalse(OAuthLinkPolicy.isBlockedInWebView("x", "https://twitter.com/i/flow/login"))
        assertFalse(OAuthLinkPolicy.isBlockedInWebView("instagram", "https://accounts.google.com/o/oauth2"))
        assertFalse(OAuthLinkPolicy.isBlockedInWebView("x", null))
        assertFalse(OAuthLinkPolicy.isBlockedInWebView("x", "not a url"))
    }
}
