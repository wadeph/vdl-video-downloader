package com.vdl.android.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthErrorCodesTest {

    @Test
    fun emailErrorsMap() {
        assertEquals(AuthError.InvalidEmail, AuthErrorCodes.map("ERROR_INVALID_EMAIL"))
        assertEquals(AuthError.InvalidEmail, AuthErrorCodes.map("ERROR_MISSING_EMAIL"))
        assertEquals(AuthError.WeakPassword, AuthErrorCodes.map("ERROR_WEAK_PASSWORD"))
        assertEquals(AuthError.EmailAlreadyInUse, AuthErrorCodes.map("ERROR_EMAIL_ALREADY_IN_USE"))
    }

    @Test
    fun credentialErrorsMap() {
        assertEquals(AuthError.InvalidCredentials, AuthErrorCodes.map("ERROR_WRONG_PASSWORD"))
        assertEquals(AuthError.InvalidCredentials, AuthErrorCodes.map("ERROR_INVALID_CREDENTIAL"))
        assertEquals(
            AuthError.InvalidCredentials,
            AuthErrorCodes.map("ERROR_INVALID_LOGIN_CREDENTIALS"),
        )
        assertEquals(AuthError.InvalidCredentials, AuthErrorCodes.map("ERROR_USER_NOT_FOUND"))
    }

    @Test
    fun throttlingAndNetworkMap() {
        assertEquals(AuthError.TooManyRequests, AuthErrorCodes.map("ERROR_TOO_MANY_REQUESTS"))
        assertEquals(AuthError.Network, AuthErrorCodes.map("ERROR_NETWORK_REQUEST_FAILED"))
    }

    @Test
    fun accountStateErrorsMap() {
        assertEquals(AuthError.UserDisabled, AuthErrorCodes.map("ERROR_USER_DISABLED"))
        assertEquals(AuthError.RequiresRecentLogin, AuthErrorCodes.map("ERROR_REQUIRES_RECENT_LOGIN"))
        assertEquals(
            AuthError.OperationNotAllowed,
            AuthErrorCodes.map("ERROR_OPERATION_NOT_ALLOWED"),
        )
    }

    @Test
    fun expiredSessionsMap() {
        assertEquals(AuthError.SessionExpired, AuthErrorCodes.map("ERROR_USER_TOKEN_EXPIRED"))
        assertEquals(AuthError.SessionExpired, AuthErrorCodes.map("ERROR_INVALID_USER_TOKEN"))
    }

    @Test
    fun unknownAndNullFallBack() {
        assertEquals(AuthError.Unknown, AuthErrorCodes.map("SOMETHING_ELSE"))
        assertEquals(AuthError.Unknown, AuthErrorCodes.map(null))
    }
}
