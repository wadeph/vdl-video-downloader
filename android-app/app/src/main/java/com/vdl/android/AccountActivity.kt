package com.vdl.android

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vdl.android.auth.AuthError
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthResult
import com.vdl.android.auth.AuthUser
import com.vdl.android.auth.DeleteResult
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudRepository
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.databinding.ActivityAccountBinding
import com.vdl.android.databinding.DialogReauthBinding
import com.vdl.android.ui.auth.AuthConfigBanner
import com.vdl.android.ui.auth.AuthTexts
import kotlinx.coroutines.launch

/** VDL 账号页：邮箱、验证状态、重置密码、退出登录与删除账号。 */
class AccountActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAccountBinding
    private val repository by lazy { AuthRepository.get(this) }
    private val cloudRepository by lazy { CloudRepository.get(this) }

    private var currentUser: AuthUser? = null
    private var deleting = false
    private var progressDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityAccountBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        AuthConfigBanner.bind(binding.configBanner, this, repository.isConfigured)
        binding.backButton.setOnClickListener { finish() }
        binding.profileButton.setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        binding.loginButton.setOnClickListener { openAuth(AuthActivity.SCREEN_LOGIN) }
        binding.verifyButton.setOnClickListener { openAuth(AuthActivity.SCREEN_VERIFY) }
        binding.resetButton.setOnClickListener { openAuth(AuthActivity.SCREEN_RESET) }
        binding.logoutButton.setOnClickListener { confirmLogout() }
        binding.deleteButton.setOnClickListener { confirmDelete() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.observeAuthState().collect { render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!repository.isConfigured) return
        val expectedUid = repository.currentUser()?.uid ?: return
        lifecycleScope.launch {
            val result = repository.refreshEmailVerification()
            // An older request's failure must not replace the new account's UI.
            if (repository.currentUser()?.uid != expectedUid) return@launch
            when (result) {
                is AuthResult.Success -> render(result.value)
                is AuthResult.Failure ->
                    if (result.error == AuthError.SessionExpired) {
                        val wasSignedIn = currentUser != null
                        render(null)
                        if (wasSignedIn) {
                            Toast.makeText(
                                this@AccountActivity,
                                R.string.auth_error_session_expired,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
            }
        }
    }

    override fun onDestroy() {
        progressDialog?.dismiss()
        progressDialog = null
        super.onDestroy()
    }

    private fun render(user: AuthUser?) {
        currentUser = user
        val configured = repository.isConfigured
        binding.signedInCard.isVisible = user != null
        binding.signedOutCard.isVisible = user == null
        binding.loginButton.isEnabled = configured

        if (user == null) return

        binding.emailText.text =
            user.email.ifBlank { getString(R.string.auth_account_unknown_email) }
        binding.avatarInitial.text =
            user.email.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        binding.statusText.text = getString(
            if (user.emailVerified) R.string.auth_status_verified
            else R.string.auth_status_unverified,
        )
        binding.statusText.setTextColor(
            ContextCompat.getColor(
                this,
                if (user.emailVerified) R.color.vdl_success else R.color.vdl_warning,
            ),
        )
        binding.verificationHint.text = getString(
            if (user.emailVerified) R.string.auth_verified_hint
            else R.string.auth_unverified_hint,
        )
        binding.verifyButton.isVisible = !user.emailVerified
        binding.profileButton.isEnabled = configured && !deleting
        binding.verifyButton.isEnabled = configured && !deleting
        binding.resetButton.isEnabled = configured && !deleting
        binding.logoutButton.isEnabled = !deleting
        binding.deleteButton.isEnabled = configured && !deleting
    }

    private fun openAuth(screen: String) {
        startActivity(
            Intent(this, AuthActivity::class.java)
                .putExtra(AuthActivity.EXTRA_SCREEN, screen)
                .putExtra(AuthActivity.EXTRA_EMAIL, currentUser?.email.orEmpty()),
        )
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_logout_title)
            .setMessage(R.string.auth_logout_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.auth_logout_action) { _, _ ->
                repository.signOut()
                Toast.makeText(this, R.string.auth_logout_done, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun confirmDelete() {
        val email = currentUser?.email.orEmpty()
            .ifBlank { getString(R.string.auth_account_unknown_email) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_delete_title)
            .setMessage(getString(R.string.auth_delete_message, email))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.auth_delete_confirm) { _, _ -> requestDelete(null) }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.vdl_error))
        }
        dialog.show()
    }

    /** password 为 null 表示尚未重新验证；必要时会弹出确认身份对话框。 */
    private fun requestDelete(password: String?) {
        if (deleting) return
        deleting = true
        showProgressDialog()
        lifecycleScope.launch {
            if (password != null) {
                when (val auth = repository.reauthenticate(password)) {
                    is AuthResult.Failure -> {
                        hideProgressDialog()
                        deleting = false
                        Toast.makeText(
                            this@AccountActivity,
                            R.string.auth_reauth_failed,
                            Toast.LENGTH_SHORT,
                        ).show()
                        showReauthDialog()
                        return@launch
                    }

                    is AuthResult.Success -> Unit
                }
            }

            // Confirm identity before any destructive operation. Cancelling the
            // password dialog must leave the user's cloud library intact.
            if (repository.requiresRecentLogin()) {
                hideProgressDialog()
                deleting = false
                showReauthDialog()
                return@launch
            }

            // 先清理云端视频与元数据；失败时中止删除账号，避免账号已删除但云端数据残留。
            cloudRepository.cancelUploads()
            try {
                cloudRepository.deleteAccountCloudData()
            } catch (error: CloudException) {
                hideProgressDialog()
                deleting = false
                Toast.makeText(
                    this@AccountActivity,
                    getString(
                        R.string.auth_delete_cloud_failed,
                        CloudTexts.error(this@AccountActivity, error.error),
                    ),
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }

            when (val result = repository.deleteAccount()) {
                is DeleteResult.Deleted -> {
                    hideProgressDialog()
                    deleting = false
                    val message = result.profileError?.let {
                        getString(
                            R.string.auth_delete_profile_warning,
                            AuthTexts.profileError(this@AccountActivity, it),
                        )
                    } ?: getString(R.string.auth_delete_done)
                    Toast.makeText(this@AccountActivity, message, Toast.LENGTH_LONG).show()
                    finish()
                }

                is DeleteResult.NeedsRecentLogin -> {
                    hideProgressDialog()
                    deleting = false
                    if (result.profileDeleted) {
                        Toast.makeText(
                            this@AccountActivity,
                            R.string.auth_delete_profile_removed_reauth,
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    showReauthDialog()
                }

                is DeleteResult.Failed -> {
                    hideProgressDialog()
                    deleting = false
                    val detail = AuthTexts.error(this@AccountActivity, result.error)
                    val message = if (result.profileDeleted) {
                        getString(R.string.auth_delete_partial_failure, detail)
                    } else {
                        detail
                    }
                    Toast.makeText(this@AccountActivity, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showReauthDialog() {
        val dialogBinding = DialogReauthBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_reauth_title)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.auth_reauth_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = dialogBinding.reauthPasswordEdit.text?.toString().orEmpty()
                if (password.isEmpty()) {
                    dialogBinding.reauthPasswordInput.error =
                        getString(R.string.auth_field_password_required)
                    return@setOnClickListener
                }
                dialog.dismiss()
                requestDelete(password)
            }
        }
        dialog.show()
    }

    private fun showProgressDialog() {
        progressDialog?.dismiss()
        progressDialog = MaterialAlertDialogBuilder(this)
            .setMessage(R.string.auth_delete_progress)
            .setCancelable(false)
            .show()
    }

    private fun hideProgressDialog() {
        progressDialog?.dismiss()
        progressDialog = null
    }
}
