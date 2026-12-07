package com.vdl.android.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vdl.android.AccountActivity
import com.vdl.android.PlatformSessionActivity
import com.vdl.android.R
import com.vdl.android.auth.AuthRepository
import com.vdl.android.data.CookieText
import com.vdl.android.data.PlatformSessionStore
import com.vdl.android.databinding.FragmentSettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** “我的”Tab：账号、平台会话连接、语言与版本信息。 */
class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val authRepository by lazy { AuthRepository.get(requireContext()) }
    private val sessionStore by lazy { PlatformSessionStore(requireContext()) }

    private val platformSessionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        refreshStatus()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.accountCard.setOnClickListener {
            startActivity(Intent(requireContext(), AccountActivity::class.java))
        }
        binding.languageCard.setOnClickListener { showLanguageDialog() }
        binding.rowInstagram.setOnClickListener {
            openPlatformSession(CookieText.PLATFORM_INSTAGRAM)
        }
        binding.rowYoutube.setOnClickListener {
            openPlatformSession(CookieText.PLATFORM_YOUTUBE)
        }
        binding.rowX.setOnClickListener {
            openPlatformSession(CookieText.PLATFORM_X)
        }

        binding.versionText.text = getString(R.string.about_version, versionName())
        refreshStatus()
        refreshAccountSummary()
        refreshLanguageSummary()
    }

    override fun onResume() {
        super.onResume()
        if (_binding == null) return
        refreshAccountSummary()
        refreshLanguageSummary()
        refreshStatus()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun openPlatformSession(platform: String) {
        platformSessionLauncher.launch(
            Intent(requireContext(), PlatformSessionActivity::class.java)
                .putExtra(PlatformSessionActivity.EXTRA_PLATFORM, platform),
        )
    }

    private fun showLanguageDialog() {
        val labels = arrayOf(
            getString(R.string.language_summary_system),
            getString(R.string.language_english),
            getString(R.string.language_chinese),
        )
        MaterialAlertDialogBuilder(requireContext())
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

    private fun refreshStatus() {
        if (_binding == null) return
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { sessionStore.savedPlatforms() }
            if (_binding == null) return@launch
            bindStatus(binding.statusInstagram, CookieText.PLATFORM_INSTAGRAM in saved)
            bindStatus(binding.statusYoutube, CookieText.PLATFORM_YOUTUBE in saved)
            bindStatus(binding.statusX, CookieText.PLATFORM_X in saved)
        }
    }

    private fun bindStatus(view: TextView, saved: Boolean) {
        view.setText(if (saved) R.string.session_saved else R.string.session_not_saved)
        view.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (saved) R.color.vdl_primary else R.color.vdl_on_surface_variant,
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun versionName(): String = runCatching {
        requireContext().packageManager
            .getPackageInfo(requireContext().packageName, 0)
            .versionName
    }.getOrNull().orEmpty()

    private companion object {
        const val LANGUAGE_SYSTEM = 0
        const val LANGUAGE_ENGLISH = 1
        const val LANGUAGE_CHINESE = 2
    }
}
