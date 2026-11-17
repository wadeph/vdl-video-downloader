package com.vdl.android

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.data.CookieText
import com.vdl.android.databinding.ActivityCookieLoginBinding

/**
 * 应用内平台登录页（Instagram / X）：登录成功后把 WebView Cookie 转成 Netscape 内容返回。
 * 只保存 Cookie，不接触账号密码；YouTube 因 Google 禁止嵌入式登录，改用“粘贴 Cookie”入口。
 */
class CookieLoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCookieLoginBinding
    private lateinit var platform: PlatformSpec
    private var autoSaveScheduled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityCookieLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        platform = platformFor(intent.getStringExtra(EXTRA_PLATFORM))
        binding.loginTitle.setText(platform.titleRes)
        binding.loginHint.setText(platform.hintRes)

        binding.closeButton.setOnClickListener { finish() }
        binding.saveButton.setOnClickListener { saveCookies() }

        val webView = binding.webView
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = USER_AGENT
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                binding.progress.isVisible = true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.progress.isVisible = false
                scheduleAutoSave(url)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                binding.progress.isVisible = false
            }
        }
        webView.loadUrl(platform.loginUrl)

        onBackPressedDispatcher.addCallback(this) {
            if (webView.canGoBack()) webView.goBack() else finish()
        }
    }

    private fun saveCookies() {
        val header = captureCookieHeader()
        val cookieCount = header.split(';').count { it.isNotBlank() }
        val hasSession = platform.hasSession(header)
        Log.i(TAG, "${platform.key}: captured $cookieCount cookies, hasSession=$hasSession")

        if (!hasSession) {
            Snackbar.make(
                binding.root,
                R.string.login_session_missing,
                Snackbar.LENGTH_LONG,
            ).show()
            return
        }
        commitCookies(header)
    }

    private fun captureCookieHeader(): String {
        val manager = CookieManager.getInstance()
        return CookieText.mergeCookieHeaders(
            platform.cookieUrls.mapNotNull { url -> manager.getCookie(url) },
        )
    }

    /** 登录完成并离开登录页后自动保存，避免用户忘记点右上角“保存”。 */
    private fun scheduleAutoSave(url: String?) {
        if (autoSaveScheduled || url.isNullOrBlank()) return
        if (platform.blockedUrlFragments.any { url.contains(it) }) return
        if (!platform.hasSession(captureCookieHeader())) return

        autoSaveScheduled = true
        binding.webView.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            val latest = captureCookieHeader()
            if (platform.hasSession(latest)) {
                commitCookies(latest)
            } else {
                autoSaveScheduled = false
            }
        }, AUTO_SAVE_DELAY_MS)
    }

    private fun commitCookies(header: String) {
        setResult(
            RESULT_OK,
            Intent().putExtra(
                EXTRA_COOKIE_TEXT,
                CookieText.toNetscape(header, platform.domains),
            ),
        )
        finish()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        binding.webView.stopLoading()
        binding.webView.destroy()
        super.onDestroy()
    }

    private data class PlatformSpec(
        val key: String,
        val titleRes: Int,
        val hintRes: Int,
        val loginUrl: String,
        val cookieUrls: List<String>,
        val domains: List<String>,
        val hasSession: (String) -> Boolean,
        /** 命中这些片段说明还停留在登录/验证页，不做自动保存。 */
        val blockedUrlFragments: List<String>,
    )

    companion object {
        const val EXTRA_COOKIE_TEXT = "cookie_text"
        const val EXTRA_PLATFORM = "platform"
        const val PLATFORM_INSTAGRAM = "instagram"
        const val PLATFORM_X = "x"

        private const val TAG = "VDL"
        private const val AUTO_SAVE_DELAY_MS = 800L
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        private val INSTAGRAM = PlatformSpec(
            key = PLATFORM_INSTAGRAM,
            titleRes = R.string.login_title,
            hintRes = R.string.login_hint,
            loginUrl = "https://www.instagram.com/accounts/login/",
            cookieUrls = listOf(
                "https://www.instagram.com/",
                "https://www.instagram.com/accounts/login/",
                "https://i.instagram.com/",
            ),
            domains = listOf(".instagram.com"),
            hasSession = CookieText::hasInstagramSession,
            blockedUrlFragments = listOf("/accounts/", "/challenge"),
        )

        private val X = PlatformSpec(
            key = PLATFORM_X,
            titleRes = R.string.cookie_login_x_title,
            hintRes = R.string.cookie_login_x_hint,
            loginUrl = "https://x.com/i/flow/login",
            cookieUrls = listOf(
                "https://x.com/",
                "https://twitter.com/",
                "https://api.x.com/",
            ),
            domains = CookieText.X_DOMAINS,
            hasSession = CookieText::hasXSession,
            blockedUrlFragments = listOf(
                "/i/flow/login",
                "/i/flow/signup",
                "/login",
                "/account/access",
            ),
        )

        private fun platformFor(key: String?): PlatformSpec =
            if (key == PLATFORM_X) X else INSTAGRAM
    }
}
