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
 * 应用内 Instagram 登录页：登录成功后把 WebView Cookie 转成 Netscape cookies.txt 返回。
 * 只保存 Cookie，不接触账号密码。
 */
class CookieLoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCookieLoginBinding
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
        webView.loadUrl(LOGIN_URL)

        onBackPressedDispatcher.addCallback(this) {
            if (webView.canGoBack()) webView.goBack() else finish()
        }
    }

    private fun saveCookies() {
        val header = captureCookieHeader()
        val cookieCount = header.split(';').count { it.isNotBlank() }
        val hasSession = CookieText.hasInstagramSession(header)
        Log.i(TAG, "captured $cookieCount cookies, hasSession=$hasSession")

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
            COOKIE_URLS.mapNotNull { url -> manager.getCookie(url) },
        )
    }

    /** 登录完成并离开登录页后自动保存，避免用户忘记点右上角“保存”。 */
    private fun scheduleAutoSave(url: String?) {
        if (autoSaveScheduled || url.isNullOrBlank()) return
        if (url.contains("/accounts/") || url.contains("/challenge")) return
        val header = captureCookieHeader()
        if (!CookieText.hasInstagramSession(header)) return

        autoSaveScheduled = true
        binding.webView.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            val latest = captureCookieHeader()
            if (CookieText.hasInstagramSession(latest)) {
                commitCookies(latest)
            } else {
                autoSaveScheduled = false
            }
        }, AUTO_SAVE_DELAY_MS)
    }

    private fun commitCookies(header: String) {
        setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_COOKIE_TEXT, CookieText.toNetscape(header)),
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

    companion object {
        const val EXTRA_COOKIE_TEXT = "cookie_text"
        private const val TAG = "VDL"
        private const val LOGIN_URL = "https://www.instagram.com/accounts/login/"
        private const val AUTO_SAVE_DELAY_MS = 800L
        private val COOKIE_URLS = listOf(
            "https://www.instagram.com/",
            "https://www.instagram.com/accounts/login/",
            "https://i.instagram.com/",
        )
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }
}
