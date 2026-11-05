package com.vdl.android

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.auth.AuthRepository
import com.vdl.android.data.CookieStore
import com.vdl.android.data.CookieText
import com.vdl.android.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 账号管理页：Cookie 属于高级设置，不占用下载主流程。 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val cookieStore by lazy { CookieStore(this) }
    private val authRepository by lazy { AuthRepository.get(this) }

    private val openCookieFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) importCookies(uri)
    }

    private val cookieLoginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.getStringExtra(CookieLoginActivity.EXTRA_COOKIE_TEXT)
                ?.takeIf { it.isNotBlank() }
                ?.let(::saveCookies)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        binding.backButton.setOnClickListener { finish() }
        binding.accountCard.setOnClickListener {
            startActivity(Intent(this, AccountActivity::class.java))
        }
        binding.languageCard.setOnClickListener { showLanguageDialog() }
        binding.loginButton.setOnClickListener {
            cookieLoginLauncher.launch(
                Intent(this, CookieLoginActivity::class.java),
            )
        }
        binding.importButton.setOnClickListener {
            openCookieFile.launch(arrayOf("*/*"))
        }
        binding.removeButton.setOnClickListener { confirmRemoveCookies() }

        binding.versionText.text = getString(R.string.about_version, versionName())
        refreshStatus()
        refreshLanguageSummary()
    }

    override fun onResume() {
        super.onResume()
        refreshAccountSummary()
        refreshLanguageSummary()
    }

    private fun showLanguageDialog() {
        val labels = arrayOf(
            getString(R.string.language_summary_system),
            getString(R.string.language_english),
            getString(R.string.language_chinese),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language_dialog_title)
            .setSingleChoiceItems(labels, currentLanguageIndex()) { dialog, which ->
                dialog.dismiss()
                applyLanguage(which)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun currentLanguageIndex(): Int {
        val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        return when {
            tags.isBlank() -> LANGUAGE_SYSTEM
            tags.startsWith("en", ignoreCase = true) -> LANGUAGE_ENGLISH
            tags.contains("zh", ignoreCase = true) -> LANGUAGE_CHINESE
            else -> LANGUAGE_SYSTEM
        }
    }

    private fun applyLanguage(which: Int) {
        val tag = when (which) {
            LANGUAGE_ENGLISH -> "en"
            LANGUAGE_CHINESE -> "zh-CN"
            else -> null
        }
        val locales = if (tag == null) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        AppCompatDelegate.setApplicationLocales(locales)
        refreshLanguageSummary()
    }

    private fun refreshLanguageSummary() {
        binding.languageSubtitle.text = getString(
            when (currentLanguageIndex()) {
                LANGUAGE_ENGLISH -> R.string.language_english
                LANGUAGE_CHINESE -> R.string.language_chinese
                else -> R.string.language_summary_system
            },
        )
    }

    private fun refreshAccountSummary() {
        val user = authRepository.currentUser()
        binding.accountSubtitle.text = if (user == null) {
            getString(R.string.account_summary_signed_out)
        } else {
            getString(
                R.string.account_summary_signed_in,
                user.email.ifBlank { getString(R.string.auth_account_unknown_email) },
                getString(
                    if (user.emailVerified) R.string.auth_status_verified
                    else R.string.auth_status_unverified,
                ),
            )
        }
    }

    private fun importCookies(uri: Uri) {
        lifecycleScope.launch {
            cookieStore.importFrom(uri)
                .onSuccess {
                    Snackbar.make(
                        binding.root,
                        R.string.cookie_imported_message,
                        Snackbar.LENGTH_SHORT,
                    ).show()
                    refreshStatus()
                }
                .onFailure {
                    Snackbar.make(
                        binding.root,
                        getString(R.string.cookie_import_failed, it.message ?: ""),
                        Snackbar.LENGTH_LONG,
                    ).show()
                }
        }
    }

    private fun saveCookies(text: String) {
        lifecycleScope.launch {
            cookieStore.saveText(text)
                .onSuccess {
                    Snackbar.make(
                        binding.root,
                        R.string.cookie_imported_message,
                        Snackbar.LENGTH_SHORT,
                    ).show()
                    refreshStatus()
                }
                .onFailure {
                    Snackbar.make(
                        binding.root,
                        getString(R.string.cookie_import_failed, it.message ?: ""),
                        Snackbar.LENGTH_LONG,
                    ).show()
                }
        }
    }

    private fun confirmRemoveCookies() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.remove_cookie_title)
            .setMessage(R.string.remove_cookie_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove) { _, _ ->
                cookieStore.clear()
                Snackbar.make(
                    binding.root,
                    R.string.cookie_removed_message,
                    Snackbar.LENGTH_SHORT,
                ).show()
                refreshStatus()
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.vdl_error))
        }
        dialog.show()
    }

    private fun refreshStatus() {
        lifecycleScope.launch {
            val connected = withContext(Dispatchers.IO) {
                val file = cookieStore.cookieFile
                if (file.isFile) CookieText.connectedPlatforms(file.readText()) else emptySet()
            }
            renderStatus(connected)
        }
    }

    private fun renderStatus(connected: Set<String>) {
        bindStatus(binding.statusInstagram, CookieText.PLATFORM_INSTAGRAM in connected)
        bindStatus(binding.statusYoutube, CookieText.PLATFORM_YOUTUBE in connected)
        bindStatus(binding.statusX, CookieText.PLATFORM_X in connected)

        val hasCookies = cookieStore.hasCookies()
        binding.accountHint.isVisible = !hasCookies
        binding.removeButton.isVisible = hasCookies
    }

    private fun bindStatus(view: TextView, connected: Boolean) {
        view.setText(if (connected) R.string.account_connected else R.string.account_not_connected)
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (connected) R.color.vdl_primary else R.color.vdl_on_surface_variant,
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull().orEmpty()

    private companion object {
        const val LANGUAGE_SYSTEM = 0
        const val LANGUAGE_ENGLISH = 1
        const val LANGUAGE_CHINESE = 2
    }
}
