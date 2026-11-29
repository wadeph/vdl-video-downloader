package com.vdl.android

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vdl.android.data.BatchLinkParse
import com.vdl.android.data.LinkParser
import com.vdl.android.data.ParsedLink
import com.vdl.android.data.parseBatch
import com.vdl.android.ui.LinkTexts

/**
 * 分享目标：接收 Instagram / YouTube / X 分享出来的文本，确认后把规范化链接交给主界面下载。
 * 单链接沿用原来的确认弹窗；一次分享包含多个有效链接时先展示批量预览。
 */
class ShareActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val parsed = LinkParser.parseBatch(sharedText())
        when {
            parsed.links.isEmpty() -> showInvalid(
                parsed.errors.firstOrNull()
                    ?.let { LinkTexts.error(this, it) }
                    ?: getString(R.string.link_error_empty_input),
            )

            parsed.links.size == 1 && parsed.errors.isEmpty() && parsed.duplicates == 0 ->
                confirmDownload(parsed.links.first())

            else -> confirmBatch(parsed)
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

    private fun confirmBatch(parsed: BatchLinkParse) {
        val links = parsed.links.joinToString("\n") { link ->
            "• ${LinkTexts.kind(this, link.kind)} · ${link.url}"
        }
        val counts = getString(
            R.string.queue_batch_preview_counts,
            parsed.links.size,
            parsed.duplicates,
            parsed.errors.size,
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.queue_batch_preview_title)
            .setMessage("$links\n\n$counts")
            .setPositiveButton(getString(R.string.queue_add_action, parsed.links.size)) { _, _ ->
                startBatch(parsed.links)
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

    private fun startBatch(links: List<ParsedLink>) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putStringArrayListExtra(
                    MainActivity.EXTRA_SHARED_LINKS,
                    ArrayList(links.map { it.url }),
                )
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
