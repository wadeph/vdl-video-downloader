package com.vdl.android

import android.net.Uri
import android.os.Bundle
import android.widget.MediaController
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudRepository
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.databinding.ActivityCloudPlayerBinding
import kotlinx.coroutines.launch

/**
 * 云端视频播放页：先向后端申请短期 URL，再用系统 VideoView 播放。
 * 签发的 URL 不写入日志，也不持久化；页面关闭后不再持有。
 */
class CloudPlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCloudPlayerBinding
    private val repository by lazy { CloudRepository.get(this) }
    private lateinit var videoId: String
    private lateinit var mediaController: MediaController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityCloudPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        videoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        binding.title.text = title.ifBlank { getString(R.string.video_untitled) }
        binding.backButton.setOnClickListener { finish() }
        binding.retryButton.setOnClickListener { loadMedia() }
        binding.root.setOnClickListener { mediaController.show(0) }

        val controller = MediaController(this)
        controller.setAnchorView(binding.videoView)
        binding.videoView.setMediaController(controller)
        mediaController = controller

        binding.videoView.setOnPreparedListener { player ->
            binding.loading.isVisible = false
            binding.errorText.isVisible = false
            binding.retryButton.isVisible = false
            player.isLooping = false
            binding.videoView.start()
            controller.show(0)
        }
        binding.videoView.setOnErrorListener { _, _, _ ->
            showError(getString(R.string.cloud_player_error))
            true
        }

        if (videoId.isBlank()) {
            showError(getString(R.string.cloud_player_error))
        } else {
            loadMedia()
        }
    }

    private fun loadMedia() {
        if (videoId.isBlank()) return
        binding.loading.isVisible = true
        binding.errorText.isVisible = false
        binding.retryButton.isVisible = false
        lifecycleScope.launch {
            try {
                val media = repository.getMediaUrl(videoId)
                binding.videoView.setVideoURI(Uri.parse(media.url))
            } catch (error: CloudException) {
                showError(CloudTexts.error(this@CloudPlayerActivity, error.error))
            } catch (_: Exception) {
                showError(getString(R.string.cloud_error_offline))
            }
        }
    }

    private fun showError(message: String) {
        binding.loading.isVisible = false
        binding.errorText.text = message
        binding.errorText.isVisible = true
        binding.retryButton.isVisible = true
    }

    override fun onDestroy() {
        binding.videoView.stopPlayback()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO_ID = "cloud_video_id"
        const val EXTRA_TITLE = "cloud_video_title"
    }
}
