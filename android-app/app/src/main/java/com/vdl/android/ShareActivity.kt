package com.vdl.android

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vdl.android.data.LinkParser
import com.vdl.android.data.LinkResult
import com.vdl.android.data.ParsedLink
import com.vdl.android.ui.LinkTexts

/**
 * 分享目标：接收 Instagram / YouTube / X 分享出来的文本，确认后把规范化链接交给主界面下载。
 * 使用透明主题，只显示确认弹窗，不额外占用一个页面。
 */
class ShareActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (val result = LinkParser.extractShared(sharedText())) {
            is LinkResult.Valid -> confirmDownload(result.link)
            is LinkResult.Invalid -> showInvalid(LinkTexts.error(this, result.error))
        }
    }

    private fun sharedText(): String = sequenceOf(
        Intent.EXTRA_TEXT,
        Intent.EXTRA_HTML_TEXT,
        Intent.EXTRA_SUBJECT,
    ).mapNotNull { intent?.getStringExtra(it) }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()

    private fun confirmDownload(link: ParsedLink) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.share_download_title)
            .setMessage(
                getString(
                    R.string.share_download_message,
                    LinkTexts.kind(this, link.kind),
                    link.url,
                ),
            )
            .setPositiveButton(R.string.share_download_confirm) { _, _ ->
                startDownload(link.url)
            }
            .setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun startDownload(url: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SHARED_LINK, url)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    private fun showInvalid(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.share_invalid_title)
            .setMessage(message)
            .setPositiveButton(R.string.share_invalid_ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}
