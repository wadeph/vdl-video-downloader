package com.vdl.android.auth

import android.content.Context

/**
 * 账号展示信息的本地缓存（仅 uid / 邮箱 / 验证状态），用于离线时快速显示。
 *
 * 绝不写入密码、令牌或 Cookie。退出登录或切换账号时清空。
 */
class AccountStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun snapshot(): AuthUser? {
        val uid = prefs.getString(KEY_UID, null) ?: return null
        return AuthUser(
            uid = uid,
            email = prefs.getString(KEY_EMAIL, "").orEmpty(),
            emailVerified = prefs.getBoolean(KEY_VERIFIED, false),
        )
    }

    /** 账号变化时刷新缓存：登出清空，切换账号先清空旧账号信息。 */
    fun onAuthStateChanged(user: AuthUser?) {
        if (user == null) {
            clear()
            return
        }
        val cached = snapshot()
        if (cached != null && cached.uid != user.uid) {
            clear()
        }
        prefs.edit()
            .putString(KEY_UID, user.uid)
            .putString(KEY_EMAIL, user.email)
            .putBoolean(KEY_VERIFIED, user.emailVerified)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS_NAME = "vdl_account_cache"
        const val KEY_UID = "uid"
        const val KEY_EMAIL = "email"
        const val KEY_VERIFIED = "email_verified"
    }
}
