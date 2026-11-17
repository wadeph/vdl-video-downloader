package com.vdl.android.data

import java.util.Locale

/** 账号名校验错误，界面据此显示本地化提示。 */
enum class HandleError {
    EMPTY,
    LENGTH,
    CHARSET,
    RESERVED,
}

/**
 * 公开账号名规则，与后端 `normalizeHandle` 保持一致：
 * 小写字母、数字、下划线，3–20 位，且不能占用保留名。
 */
object HandleValidator {

    private val PATTERN = Regex("^[a-z0-9_]{3,20}$")

    private val RESERVED = setOf(
        "admin", "administrator", "api", "help", "official", "root", "security",
        "support", "system", "vdl", "vdlapp", "me", "profile", "settings", "null",
        "undefined", "about", "login", "logout", "signup", "download", "library",
    )

    fun normalize(raw: String): String =
        raw.trim().trimStart('@').lowercase(Locale.ROOT)

    fun validate(raw: String): HandleError? {
        val handle = normalize(raw)
        if (handle.isEmpty()) return HandleError.EMPTY
        if (handle.length !in 3..20) return HandleError.LENGTH
        if (!PATTERN.matches(handle)) return HandleError.CHARSET
        if (handle in RESERVED) return HandleError.RESERVED
        return null
    }
}
