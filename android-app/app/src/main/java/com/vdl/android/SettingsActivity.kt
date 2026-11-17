package com.vdl.android

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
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
            launchCookieLogin(CookieLoginActivity.PLATFORM_INSTAGRAM)
        }
        binding.xLoginButton.setOnClickListener {
            launchCookieLogin(CookieLoginActivity.PLATFORM_X)
        }
        binding.pasteCookieButton.setOnClickListener { showPasteCookieDialog() }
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

    private fun launchCookieLogin(platform: String) {
        cookieLoginLauncher.launch(
            Intent(this, CookieLoginActivity::class.java)
                .putExtra(CookieLoginActivity.EXTRA_PLATFORM, platform),
        )
    }

    /**
     * 粘贴 Cookie 头或 cURL：在应用内直接生成 cookies.txt，避免把文件从电脑传到手机。
     * YouTube 因 Google 禁止嵌入式登录，只能通过这里写入。
     */
    private fun showPasteCookieDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.paste_cookie_hint)
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setTextColor(ContextCompat.getColor(context, R.color.vdl_on_surface))
            setHintTextColor(ContextCompat.getColor(context, R.color.vdl_on_surface_variant))
        }
        val container = FrameLayout(this).apply {
            val horizontal = (24 * resources.displayMetrics.density).toInt()
            setPadding(horizontal, 8, horizontal, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.paste_cookie_title)
            .setMessage(R.string.paste_cookie_message)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                applyPastedCookies(input.text?.toString().orEmpty())
            }
            .show()
    }

    private fun applyPastedCookies(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) {
            Snackbar.make(binding.root, R.string.paste_cookie_empty, Snackbar.LENGTH_SHORT).show()
            return
        }
        // 已经是 Netscape 内容时直接保存（按行内的域识别平台）。
        if (text.contains('\t') && CookieText.isValid(text)) {
            val platforms = CookieText.connectedPlatforms(text).joinToString(" / ")
            saveCookies(text, platforms.ifBlank { null })
            return
        }

        val header = CookieText.extractCookieHeader(text)
        val platform = CookieText.platformOf(header)
        if (platform == null) {
            Snackbar.make(
                binding.root,
                R.string.paste_cookie_invalid,
                Snackbar.LENGTH_LONG,
            ).show()
            return
        }
        val domains = when (platform) {
            CookieText.PLATFORM_X -> CookieText.X_DOMAINS
            CookieText.PLATFORM_YOUTUBE -> CookieText.YOUTUBE_DOMAINS
            else -> listOf(".instagram.com")
        }
        saveCookies(CookieText.toNetscape(header, domains), platform)
    }

    private fun importCookies(uri: Uri) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                Snackbar.make(
                    binding.root,
                    getString(R.string.cookie_import_failed, ""),
                    Snackbar.LENGTH_LONG,
                ).show()
                return@launch
            }
            applyPastedCookies(text)
        }
    }

    /** 写入 Cookie；已有内容时按键合并，避免登录第二个平台时覆盖第一个。 */
    private fun saveCookies(text: String, platformLabel: String? = null) {
        lifecycleScope.launch {
            val merged = withContext(Dispatchers.IO) {
                val existing = if (cookieStore.cookieFile.isFile) {
                    cookieStore.cookieFile.readText()
                } else {
                    ""
                }
                if (CookieText.isValid(existing)) {
                    CookieText.mergeNetscape(existing, text)
                } else {
                    text
                }
            }
            cookieStore.saveText(merged)
                .onSuccess {
                    Snackbar.make(
                        binding.root,
                        platformLabel?.let { getString(R.string.cookie_saved_platform, it) }
                            ?: getString(R.string.cookie_imported_message),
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
