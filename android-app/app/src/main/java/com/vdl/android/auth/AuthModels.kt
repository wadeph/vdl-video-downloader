package com.vdl.android.auth

/** 当前登录用户的最小快照，不包含任何令牌或密码。 */
data class AuthUser(
    val uid: String,
    val email: String,
    val emailVerified: Boolean,
)

sealed interface AuthResult<out T> {
    data class Success<T>(val value: T) : AuthResult<T>
    data class Failure(val error: AuthError) : AuthResult<Nothing>
}

/** 删除账号时，服务端个人资料的删除结果。 */
enum class ProfileError {
    PERMISSION_DENIED,
    UNAVAILABLE,
    UNKNOWN,
}

sealed interface DeleteResult {
    /** 认证账号已删除；profileError 非空表示个人资料未能删除。 */
    data class Deleted(val profileError: ProfileError?) : DeleteResult

    /** 需要重新验证身份后才能删除；profileDeleted 表示资料是否已被提前删除。 */
    data class NeedsRecentLogin(val profileDeleted: Boolean) : DeleteResult

    /** 删除失败；profileDeleted 表示个人资料是否已被删除（用于提示部分失败）。 */
    data class Failed(val error: AuthError, val profileDeleted: Boolean) : DeleteResult
}
