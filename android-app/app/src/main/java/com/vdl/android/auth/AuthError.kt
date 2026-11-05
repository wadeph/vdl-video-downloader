package com.vdl.android.auth

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.IOException

sealed class AuthError {
    data object NotConfigured : AuthError()
    data object InvalidEmail : AuthError()
    data object WeakPassword : AuthError()
    data object EmailAlreadyInUse : AuthError()
    data object InvalidCredentials : AuthError()
    data object TooManyRequests : AuthError()
    data object Network : AuthError()
    data object UserDisabled : AuthError()
    data object RequiresRecentLogin : AuthError()
    data object OperationNotAllowed : AuthError()
    data object SessionExpired : AuthError()
    data object Unknown : AuthError()
}

/** 纯字符串映射，便于在 JVM 单元测试中直接验证。 */
object AuthErrorCodes {

    fun map(code: String?): AuthError = when (code) {
        "ERROR_INVALID_EMAIL",
        "ERROR_MISSING_EMAIL",
        -> AuthError.InvalidEmail

        "ERROR_WEAK_PASSWORD",
        "ERROR_MISSING_PASSWORD",
        -> AuthError.WeakPassword

        "ERROR_EMAIL_ALREADY_IN_USE" -> AuthError.EmailAlreadyInUse

        "ERROR_WRONG_PASSWORD",
        "ERROR_INVALID_CREDENTIAL",
        "ERROR_INVALID_LOGIN_CREDENTIALS",
        "ERROR_USER_NOT_FOUND",
        -> AuthError.InvalidCredentials

        "ERROR_TOO_MANY_REQUESTS" -> AuthError.TooManyRequests
        "ERROR_NETWORK_REQUEST_FAILED" -> AuthError.Network
        "ERROR_USER_DISABLED" -> AuthError.UserDisabled
        "ERROR_REQUIRES_RECENT_LOGIN" -> AuthError.RequiresRecentLogin
        "ERROR_OPERATION_NOT_ALLOWED" -> AuthError.OperationNotAllowed
        "ERROR_USER_TOKEN_EXPIRED",
        "ERROR_INVALID_USER_TOKEN",
        -> AuthError.SessionExpired

        else -> AuthError.Unknown
    }
}

object AuthErrorMapper {

    fun fromException(throwable: Throwable): AuthError = when (throwable) {
        is FirebaseAuthException -> AuthErrorCodes.map(throwable.errorCode)
        is FirebaseNetworkException -> AuthError.Network
        is FirebaseFirestoreException -> AuthError.Unknown
        is IOException -> AuthError.Network
        else -> AuthError.Unknown
    }
}
