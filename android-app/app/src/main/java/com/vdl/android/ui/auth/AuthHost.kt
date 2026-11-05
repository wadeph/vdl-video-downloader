package com.vdl.android.ui.auth

/** 认证页面与 [com.vdl.android.AuthActivity] 之间的导航契约。 */
interface AuthHost {
    fun openRegister()
    fun openLogin(email: String = "")
    fun openPasswordReset(email: String)
    fun openVerification(email: String)
    fun backToLogin(email: String = "")
    fun onAuthCompleted(messageRes: Int)
}
