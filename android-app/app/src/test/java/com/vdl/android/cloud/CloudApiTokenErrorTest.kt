package com.vdl.android.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudApiTokenErrorTest {

    @Test
    fun transientTokenRefreshFailuresKeepTheSession() {
        assertEquals(CloudError.OFFLINE, tokenRefreshFailure("ERROR_NETWORK_REQUEST_FAILED"))
        assertEquals(CloudError.OFFLINE, tokenRefreshFailure("ERROR_TIMEOUT"))
    }

    @Test
    fun revokedOrInvalidAccountsRequireSignOut() {
        listOf(
            "ERROR_USER_NOT_FOUND",
            "ERROR_USER_DISABLED",
            "ERROR_USER_TOKEN_EXPIRED",
            "ERROR_INVALID_USER_TOKEN",
            "ERROR_INVALID_CREDENTIAL",
        ).forEach { code ->
            assertEquals(CloudError.UNAUTHENTICATED, tokenRefreshFailure(code))
        }
    }

    @Test
    fun unknownErrorsAreNotClassifiedByThePureMapper() {
        assertNull(tokenRefreshFailure("ERROR_TOO_MANY_REQUESTS"))
        assertNull(tokenRefreshFailure(null))
    }
}
