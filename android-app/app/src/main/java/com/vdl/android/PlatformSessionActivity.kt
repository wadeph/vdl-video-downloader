package com.vdl.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.data.CookieText
import com.vdl.android.data.PlatformSessionStore
import com.vdl.android.data.SessionSaveResult
import com.vdl.android.databinding.ActivityPlatformSessionBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 单个平台的会话设置页。
 *
 * - 失败下载引导：标题为“设置 YouTube 访问”，保存成功后返回 RESULT_OK，
 *   由下载页提供“重试这个视频”。
 * - 我的 -> 平台连接：按平台添加、更新、移除，互不影响。
 */
class PlatformSessionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlatformSessionBinding
    private lateinit var store: PlatformSessionStore
    private lateinit var platform: String
    private var guided = false
    private var requestUrl: String? = null

    private val importCookies = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) importFrom(uri)
    }

    private val loginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.data?.getBooleanExtra(CookieLoginActivity.EXTRA_USE_PASTE, false) == true) {
            focusPaste()
            return@registerForActivityResult
        }
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val text = result.data
            ?.getStringExtra(CookieLoginActivity.EXTRA_COOKIE_TEXT)
            .orEmpty()
        if (text.isNotBlank()) applySession(text)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityPlatformSessionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }

        val resolved = resolvePlatform(intent.getStringExtra(EXTRA_PLATFORM))
        if (resolved == null) {
            finish()
            return
        }
        platform = resolved
        guided = intent.getBooleanExtra(EXTRA_GUIDED, false)
        requestUrl = intent.getStringExtra(EXTRA_REQUEST_URL)
        store = PlatformSessionStore(this)

        binding.sessionTitle.text = getString(
            if (guided) R.string.session_setup_title else R.string.session_manage_title,
            platform,
        )
        binding.sessionExplanation.setText(explanationRes())
        binding.sessionSignIn.isVisible = platform != CookieText.PLATFORM_YOUTUBE
        binding.sessionClose.setOnClickListener { finish() }
        binding.sessionSignIn.setOnClickListener { launchSignIn() }
        binding.sessionSave.setOnClickListener { savePasted() }
        binding.sessionImport.setOnClickListener { importCookies.launch(arrayOf("*/*")) }
        binding.sessionRemove.setOnClickListener { confirmRemove() }
        refreshStatus()
        if (intent.getBooleanExtra(EXTRA_FOCUS_PASTE, false)) {
            binding.root.post { focusPaste() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) refreshStatus()
    }

    private fun launchSignIn() {
        val key = if (platform == CookieText.PLATFORM_X) {
            CookieLoginActivity.PLATFORM_X
        } else {
            CookieLoginActivity.PLATFORM_INSTAGRAM
        }
        loginLauncher.launch(
            Intent(this, CookieLoginActivity::class.java)
                .putExtra(CookieLoginActivity.EXTRA_PLATFORM, key),
        )
    }

    /** Google / Apple 登录在 WebView 内不可用时，把用户带回粘贴入口。 */
    private fun focusPaste() {
        binding.sessionPasteEdit.requestFocus()
        snackbar(R.string.session_paste_after_oauth)
    }

    private fun savePasted() {
        val text = binding.sessionPasteEdit.text?.toString().orEmpty().trim()
        if (text.isEmpty()) {
            snackbar(R.string.paste_cookie_empty)
            return
        }
        applySession(text)
    }

    private fun importFrom(uri: Uri) {
        setBusy(true)
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader().use { it.readText() }
                    }
                }.getOrNull()
            }
            setBusy(false)
            if (isFinishing || isDestroyed) return@launch
            if (text.isNullOrBlank()) {
                snackbar(getString(R.string.cookie_import_failed, getString(R.string.cookie_error_read)))
                return@launch
            }
            if (text.length > MAX_COOKIE_CHARS) {
                snackbar(R.string.cookie_error_too_large)
                return@launch
            }
            applySession(text)
        }
    }

    private fun applySession(text: String) {
        setBusy(true)
        lifecycleScope.launch {
            val result = store.save(text, platform)
            setBusy(false)
            if (isFinishing || isDestroyed) return@launch
            when (result) {
                SessionSaveResult.Saved -> finishSaved()
                is SessionSaveResult.WrongPlatform -> showWrongPlatform(result.detected)
                SessionSaveResult.Invalid -> snackbar(R.string.paste_cookie_invalid)
                is SessionSaveResult.Failed ->
                    snackbar(getString(R.string.cookie_import_failed, result.message))
            }
        }
    }

    private fun finishSaved() {
        Toast.makeText(this, R.string.session_saved, Toast.LENGTH_SHORT).show()
        setResult(
            RESULT_OK,
            Intent()
                .putExtra(EXTRA_PLATFORM, platform)
                .putExtra(EXTRA_REQUEST_URL, requestUrl),
        )
        finish()
    }

    /** 选错平台时解释原因并停留在当前页面，用户可以直接重新选择或粘贴。 */
    private fun showWrongPlatform(detected: Set<String>) {
        val detectedLabel = detected.joinToString(" / ").ifBlank {
            getString(R.string.session_unknown_platform)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.session_wrong_platform_title)
            .setMessage(
                getString(R.string.session_wrong_platform_message, detectedLabel, platform),
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun confirmRemove() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.session_remove_title, platform))
            .setMessage(getString(R.string.session_remove_message, platform))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove) { _, _ -> removeSession() }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.vdl_error))
        }
        dialog.show()
    }

    private fun removeSession() {
        lifecycleScope.launch {
            val removed = store.remove(platform)
            if (isFinishing || isDestroyed) return@launch
            if (removed) {
                binding.sessionPasteEdit.setText("")
                snackbar(getString(R.string.session_removed, platform))
                refreshStatus()
            } else {
                snackbar(getString(R.string.cookie_import_failed, ""))
            }
        }
    }

    private fun refreshStatus() {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { store.hasSession(platform) }
            if (isFinishing || isDestroyed) return@launch
            binding.sessionStatus.setText(
                if (saved) R.string.session_saved else R.string.session_not_saved,
            )
            binding.sessionStatus.setTextColor(
                ContextCompat.getColor(
                    this@PlatformSessionActivity,
                    if (saved) R.color.vdl_primary else R.color.vdl_on_surface_variant,
                ),
            )
            binding.sessionSave.setText(
                if (saved) R.string.session_action_update else R.string.session_action_add,
            )
            binding.sessionSignIn.setText(
                when (platform) {
                    CookieText.PLATFORM_X ->
                        if (saved) R.string.session_update_x else R.string.account_x_login
                    else ->
                        if (saved) R.string.session_update_instagram
                        else R.string.account_instagram_login
                },
            )
            binding.sessionRemove.isVisible = saved
        }
    }

    private fun setBusy(busy: Boolean) {
        binding.sessionSave.isEnabled = !busy
        binding.sessionImport.isEnabled = !busy
        binding.sessionSignIn.isEnabled = !busy
        binding.sessionRemove.isEnabled = !busy
    }

    private fun snackbar(resId: Int) {
        Snackbar.make(binding.root, resId, Snackbar.LENGTH_LONG).show()
    }

    private fun snackbar(text: String) {
        Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG).show()
    }

    private fun explanationRes(): Int = when (platform) {
        CookieText.PLATFORM_YOUTUBE -> R.string.session_explanation_youtube
        CookieText.PLATFORM_X -> R.string.session_explanation_x
        else -> R.string.session_explanation_instagram
    }

    companion object {
        const val EXTRA_PLATFORM = "platform"
        const val EXTRA_GUIDED = "guided"
        const val EXTRA_REQUEST_URL = "request_url"
        const val EXTRA_FOCUS_PASTE = "focus_paste"

        private const val MAX_COOKIE_CHARS = 512 * 1024

        /** 接受 "youtube" / "YouTube" 等形式，统一为 CookieText 的平台名。 */
        fun resolvePlatform(raw: String?): String? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "youtube" -> CookieText.PLATFORM_YOUTUBE
            "instagram" -> CookieText.PLATFORM_INSTAGRAM
            "x", "twitter" -> CookieText.PLATFORM_X
            else -> null
        }
    }
}
