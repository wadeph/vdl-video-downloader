package com.vdl.android.ui.auth

import android.content.Context
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vdl.android.R
import com.vdl.android.auth.AuthError
import com.vdl.android.auth.AuthFieldError
import com.vdl.android.auth.ProfileError
import com.vdl.android.databinding.ViewAuthConfigBannerBinding

object AuthTexts {

    fun fieldError(context: Context, error: AuthFieldError): String = context.getString(
        when (error) {
            AuthFieldError.EMAIL_REQUIRED -> R.string.auth_field_email_required
            AuthFieldError.EMAIL_INVALID -> R.string.auth_field_email_invalid
            AuthFieldError.PASSWORD_REQUIRED -> R.string.auth_field_password_required
            AuthFieldError.PASSWORD_TOO_SHORT -> R.string.auth_field_password_short
            AuthFieldError.PASSWORD_TOO_WEAK -> R.string.auth_field_password_weak
            AuthFieldError.CONFIRM_REQUIRED -> R.string.auth_field_confirm_required
            AuthFieldError.PASSWORD_MISMATCH -> R.string.auth_field_password_mismatch
        },
    )

    fun error(context: Context, error: AuthError): String = context.getString(
        when (error) {
            AuthError.NotConfigured -> R.string.auth_error_not_configured
            AuthError.InvalidEmail -> R.string.auth_error_invalid_email
            AuthError.WeakPassword -> R.string.auth_error_weak_password
            AuthError.EmailAlreadyInUse -> R.string.auth_error_email_in_use
            AuthError.InvalidCredentials -> R.string.auth_error_invalid_credentials
            AuthError.TooManyRequests -> R.string.auth_error_too_many_requests
            AuthError.Network -> R.string.auth_error_network
            AuthError.UserDisabled -> R.string.auth_error_user_disabled
            AuthError.RequiresRecentLogin -> R.string.auth_error_recent_login
            AuthError.OperationNotAllowed -> R.string.auth_error_operation_not_allowed
            AuthError.SessionExpired -> R.string.auth_error_session_expired
            AuthError.Unknown -> R.string.auth_error_unknown
        },
    )

    fun profileError(context: Context, error: ProfileError): String = context.getString(
        when (error) {
            ProfileError.PERMISSION_DENIED -> R.string.profile_error_permission
            ProfileError.UNAVAILABLE -> R.string.profile_error_unavailable
            ProfileError.UNKNOWN -> R.string.profile_error_unknown
        },
    )
}

object AuthConfigBanner {

    /** 未配置后端时显示提示卡；配置完整时整块隐藏。 */
    fun bind(binding: ViewAuthConfigBannerBinding, context: Context, configured: Boolean) {
        binding.root.isVisible = !configured
        binding.configHelp.setOnClickListener { showSteps(context) }
    }

    fun showSteps(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.auth_config_title)
            .setMessage(R.string.auth_config_steps)
            .setPositiveButton(R.string.auth_config_dialog_ok, null)
            .show()
    }
}
