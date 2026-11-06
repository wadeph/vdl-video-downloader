package com.vdl.android.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthSessionPolicyTest {
    private var uid: String? = "alice"
    private var time = 1_000_000L
    private val policy = AuthSessionPolicy(currentUid = { uid }, now = { time })

    @Test
    fun oldAccountsFailedRequestCannotLogOutNewAccount() {
        uid = "bob"
        var signedOut = false

        policy.invalidateIfCurrent("alice") { signedOut = true; uid = null }

        assertFalse(signedOut)
        assertTrue(uid == "bob")
    }

    @Test
    fun lateReauthenticationCannotGrantRecentLoginToNewAccount() {
        uid = "bob"

        assertFalse(policy.recordReauthentication("alice"))
        assertTrue(policy.requiresRecentLogin("bob", serverSignInAt = 1L))
    }

    @Test
    fun reauthenticationDoesNotCarryAcrossAccounts() {
        assertTrue(policy.recordReauthentication("alice"))
        assertFalse(policy.requiresRecentLogin("alice", serverSignInAt = 1L))

        uid = "bob"

        assertTrue(policy.requiresRecentLogin("bob", serverSignInAt = 1L))
    }

    @Test
    fun oldAccountFailureDoesNotClearNewAccountsRecentAuthentication() {
        uid = "bob"
        policy.recordReauthentication("bob")

        policy.invalidateIfCurrent("alice") { error("Must not invalidate bob") }

        assertFalse(policy.requiresRecentLogin("bob", serverSignInAt = 1L))
    }

    @Test
    fun currentAccountsInvalidSessionStillLogsOutAndClearsRecentAuthentication() {
        policy.recordReauthentication("alice")

        policy.invalidateIfCurrent("alice") { uid = null }
        uid = "alice"

        assertTrue(policy.requiresRecentLogin("alice", serverSignInAt = 1L))
    }

    @Test
    fun recentAuthenticationExpiresAfterFiveMinutes() {
        policy.recordReauthentication("alice")
        time += 5 * 60 * 1_000L + 1

        assertTrue(policy.requiresRecentLogin("alice", serverSignInAt = 1L))
    }

    @Test
    fun futureSignInTimestampDoesNotBypassRecentAuthentication() {
        assertTrue(policy.requiresRecentLogin("alice", serverSignInAt = time + 60_000L))
    }
}
