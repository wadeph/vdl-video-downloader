package com.vdl.android.auth

/** 表单字段级校验错误，界面据此显示行内提示。 */
enum class AuthFieldError {
    EMAIL_REQUIRED,
    EMAIL_INVALID,
    PASSWORD_REQUIRED,
    PASSWORD_TOO_SHORT,
    PASSWORD_TOO_WEAK,
    CONFIRM_REQUIRED,
    PASSWORD_MISMATCH,
}

object AuthValidator {

    const val MIN_PASSWORD_LENGTH = 8

    private val emailPattern =
        Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val letterPattern = Regex("[A-Za-z]")
    private val digitPattern = Regex("[0-9]")

    fun validateEmail(email: String): AuthFieldError? {
        val value = email.trim()
        return when {
            value.isEmpty() -> AuthFieldError.EMAIL_REQUIRED
            !emailPattern.matches(value) -> AuthFieldError.EMAIL_INVALID
            else -> null
        }
    }

    /** 注册时使用：至少 8 位，且同时包含字母与数字。 */
    fun validatePassword(password: String): AuthFieldError? = when {
        password.isEmpty() -> AuthFieldError.PASSWORD_REQUIRED
        password.length < MIN_PASSWORD_LENGTH -> AuthFieldError.PASSWORD_TOO_SHORT
        !letterPattern.containsMatchIn(password) || !digitPattern.containsMatchIn(password) ->
            AuthFieldError.PASSWORD_TOO_WEAK
        else -> null
    }

    /** 登录时只要求非空，不服务端强加复杂度限制。 */
    fun validateLoginPassword(password: String): AuthFieldError? =
        if (password.isEmpty()) AuthFieldError.PASSWORD_REQUIRED else null

    fun validateConfirmation(password: String, confirmation: String): AuthFieldError? = when {
        confirmation.isEmpty() -> AuthFieldError.CONFIRM_REQUIRED
        password != confirmation -> AuthFieldError.PASSWORD_MISMATCH
        else -> null
    }
}
