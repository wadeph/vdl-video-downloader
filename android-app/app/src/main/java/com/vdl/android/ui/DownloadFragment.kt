package com.vdl.android.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.CookieLoginActivity
import com.vdl.android.MainActivity
import com.vdl.android.PlatformSessionActivity
import com.vdl.android.R
import com.vdl.android.VdlApp
import com.vdl.android.data.CookieText
import com.vdl.android.data.PlatformSessionStore
import com.vdl.android.data.SessionSaveResult
import com.vdl.android.databinding.FragmentDownloadBinding
import com.vdl.android.download.DownloadRecovery
import com.vdl.android.download.DownloadUiState
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.formatEta
import kotlinx.coroutines.launch

class DownloadFragment : Fragment() {

    private var _binding: FragmentDownloadBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DownloadViewModel by activityViewModels()

    /** 从失败卡片的“设置 YouTube 访问 / 登录 Instagram / 登录 X”返回。 */
    private val platformSessionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val platform = data.getStringExtra(PlatformSessionActivity.EXTRA_PLATFORM)
            ?: return@registerForActivityResult
        viewModel.onPlatformSessionSaved(
            platform = platform,
            requestUrl = data.getStringExtra(PlatformSessionActivity.EXTRA_REQUEST_URL),
        )
    }

    private var pendingSignInUrl: String? = null

    /** Instagram / X 从失败卡片直接进入现有应用内登录。 */
    private val platformSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.data?.getBooleanExtra(CookieLoginActivity.EXTRA_USE_PASTE, false) == true) {
            val requestUrl = pendingSignInUrl
            pendingSignInUrl = null
            platformSessionLauncher.launch(
                Intent(requireContext(), PlatformSessionActivity::class.java)
                    .putExtra(PlatformSessionActivity.EXTRA_PLATFORM, CookieText.PLATFORM_X)
                    .putExtra(PlatformSessionActivity.EXTRA_GUIDED, true)
                    .putExtra(PlatformSessionActivity.EXTRA_REQUEST_URL, requestUrl)
                    .putExtra(PlatformSessionActivity.EXTRA_FOCUS_PASTE, true),
            )
            return@registerForActivityResult
        }
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val text = result.data
            ?.getStringExtra(CookieLoginActivity.EXTRA_COOKIE_TEXT)
            .orEmpty()
        if (text.isBlank()) return@registerForActivityResult

        val detectedPlatforms = CookieText.connectedPlatforms(text)
        val platform = if (detectedPlatforms.size == 1) {
            detectedPlatforms.first()
        } else {
            CookieText.platformOf(CookieText.extractCookieHeader(text))
        } ?: return@registerForActivityResult
        val requestUrl = pendingSignInUrl
        pendingSignInUrl = null
        val store = PlatformSessionStore(requireContext())
        lifecycleScope.launch {
            val saveResult = store.save(text, platform)
            when (saveResult) {
                SessionSaveResult.Saved ->
                    viewModel.onPlatformSessionSaved(platform, requestUrl)

                is SessionSaveResult.WrongPlatform -> if (_binding != null) {
                    Snackbar.make(
                        binding.root,
                        getString(
                            R.string.session_wrong_platform_message,
                            saveResult.detected.joinToString(" / "),
                            platform,
                        ),
                        Snackbar.LENGTH_LONG,
                    ).show()
                }

                SessionSaveResult.Invalid -> if (_binding != null) {
                    Snackbar.make(binding.root, R.string.paste_cookie_invalid, Snackbar.LENGTH_LONG)
                        .show()
                }

                is SessionSaveResult.Failed -> if (_binding != null) {
                    Snackbar.make(
                        binding.root,
                        getString(R.string.cookie_import_failed, saveResult.message),
                        Snackbar.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private var loadedThumbnailUrl: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDownloadBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pendingSignInUrl = savedInstanceState?.getString(KEY_PENDING_SIGN_IN_URL)
        setupInput()
        setupActions()
        observeState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_SIGN_IN_URL, pendingSignInUrl)
    }

    private fun consumeSharedLink(url: String) {
        binding.linkEdit.setText(url)
        binding.linkEdit.setSelection(url.length)

        val busy = viewModel.state.value.let {
            it is DownloadUiState.Preparing || it is DownloadUiState.Downloading
        }
        if (busy) {
            Snackbar.make(
                binding.root,
                R.string.download_in_progress,
                Snackbar.LENGTH_SHORT,
            ).show()
            return
        }
        viewModel.startDownload(url)
    }

    private fun setupInput() {
        binding.linkInput.isEndIconVisible = false
        binding.linkEdit.doAfterTextChanged { text ->
            binding.linkInput.isEndIconVisible = !text.isNullOrEmpty()
        }
        binding.linkInput.setEndIconOnClickListener {
            binding.linkEdit.setText("")
            binding.linkEdit.requestFocus()
        }
        binding.pasteButton.setOnClickListener { pasteFromClipboard() }
        binding.linkEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
    }

    private fun setupActions() {
        binding.downloadButton.setOnClickListener { submit() }
        binding.cancelButton.setOnClickListener { viewModel.cancelDownload() }
        binding.retryButton.setOnClickListener { retryCurrent() }
        binding.recoveryButton.setOnClickListener { openPlatformSetup() }
        binding.viewLibraryButton.setOnClickListener {
            (requireActivity() as MainActivity).openLibraryTab()
        }
    }

    /** 失败后的重试：补过会话的走同一链接的受控重试，其余沿用原重试入口。 */
    private fun retryCurrent() {
        val state = viewModel.state.value
        if (state is DownloadUiState.Error && state.retryAfterSetup) {
            viewModel.retryFailedVideo()
        } else {
            viewModel.retry()
        }
    }

    /** 按失败分类与链接平台打开正确的设置页，不经过 VDL 账号。 */
    private fun openPlatformSetup() {
        val state = viewModel.state.value as? DownloadUiState.Error ?: return
        when (state.recovery) {
            DownloadRecovery.SETUP_YOUTUBE -> {
                val platform = state.platform ?: return
                platformSessionLauncher.launch(
                    Intent(requireContext(), PlatformSessionActivity::class.java)
                        .putExtra(PlatformSessionActivity.EXTRA_PLATFORM, platform)
                        .putExtra(PlatformSessionActivity.EXTRA_GUIDED, true)
                        .putExtra(PlatformSessionActivity.EXTRA_REQUEST_URL, state.failedUrl),
                )
            }

            DownloadRecovery.SIGN_IN_INSTAGRAM ->
                launchPlatformSignIn(CookieText.PLATFORM_INSTAGRAM, state.failedUrl)

            DownloadRecovery.SIGN_IN_X ->
                launchPlatformSignIn(CookieText.PLATFORM_X, state.failedUrl)

            DownloadRecovery.OPEN_PLATFORM_SETTINGS ->
                (requireActivity() as MainActivity).openMyTab()

            else -> Unit
        }
    }

    /** 直接打开现有 WebView 登录；成功后保存该平台会话并提示“重试这个视频”。 */
    private fun launchPlatformSignIn(platform: String, requestUrl: String?) {
        pendingSignInUrl = requestUrl
        val key = if (platform == CookieText.PLATFORM_X) {
            CookieLoginActivity.PLATFORM_X
        } else {
            CookieLoginActivity.PLATFORM_INSTAGRAM
        }
        platformSignInLauncher.launch(
            Intent(requireContext(), CookieLoginActivity::class.java)
                .putExtra(CookieLoginActivity.EXTRA_PLATFORM, key),
        )
    }

    private fun submit() {
        val input = binding.linkEdit.text?.toString().orEmpty()
        hideKeyboard()
        viewModel.startDownload(input)
    }

    private fun pasteFromClipboard() {
        val clipboard = requireContext()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(requireContext())
            ?.toString()

        if (text.isNullOrBlank()) {
            Snackbar.make(binding.root, R.string.clipboard_empty, Snackbar.LENGTH_SHORT).show()
            return
        }
        binding.linkEdit.setText(text)
        binding.linkEdit.setSelection(text.length)
    }

    private fun hideKeyboard() {
        val imm = requireContext()
            .getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.linkEdit.windowToken, 0)
        binding.linkEdit.clearFocus()
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collect { render(it) }
                }
                launch {
                    viewModel.pendingSharedLink.collect { url ->
                        if (url == null) return@collect
                        viewModel.consumeSharedLink()
                        consumeSharedLink(url)
                    }
                }
            }
        }
    }

    private fun render(state: DownloadUiState) {
        val busy = state is DownloadUiState.Preparing || state is DownloadUiState.Downloading

        binding.linkInput.isEnabled = !busy
        binding.pasteButton.isEnabled = !busy
        binding.downloadButton.isEnabled = !busy
        binding.downloadButton.setText(
            when (state) {
                DownloadUiState.Preparing -> R.string.inspecting_button
                is DownloadUiState.Downloading -> R.string.downloading_button
                else -> R.string.start_download
            },
        )

        binding.statusCard.isVisible = state !is DownloadUiState.Idle
        binding.statusThumbnailCard.isVisible = false
        binding.statusSubtitle.isVisible = false
        binding.statusDetail.isVisible = false
        binding.progressIndicator.isVisible = false
        binding.statusProgressText.isVisible = false
        binding.cancelButton.isVisible = false
        binding.recoveryButton.isVisible = false
        binding.retryButton.isVisible = false
        binding.viewLibraryButton.isVisible = false

        val primary = ContextCompat.getColor(requireContext(), R.color.vdl_primary)
        val error = ContextCompat.getColor(requireContext(), R.color.vdl_error)
        val success = ContextCompat.getColor(requireContext(), R.color.vdl_success)
        val neutral = ContextCompat.getColor(requireContext(), R.color.vdl_on_surface_variant)

        when (state) {
            DownloadUiState.Idle -> {
                loadedThumbnailUrl = null
                return
            }

            DownloadUiState.Preparing -> {
                loadedThumbnailUrl = null
                binding.statusIcon.setImageResource(R.drawable.ic_download)
                binding.statusIcon.setColorFilter(primary)
                binding.statusTitle.setText(R.string.status_preparing_title)
                binding.statusDetail.setText(R.string.status_preparing_detail)
                binding.statusDetail.isVisible = true
                binding.progressIndicator.isVisible = true
                binding.progressIndicator.isIndeterminate = true
                binding.cancelButton.isVisible = true
            }

            is DownloadUiState.Downloading -> {
                val thumbnailUrl = state.thumbnailUrl
                if (!thumbnailUrl.isNullOrBlank()) {
                    binding.statusThumbnailCard.isVisible = true
                    loadThumbnail(thumbnailUrl)
                } else {
                    loadedThumbnailUrl = null
                }

                binding.statusIcon.setImageResource(R.drawable.ic_download)
                binding.statusIcon.setColorFilter(primary)
                binding.statusTitle.text = state.title.ifBlank {
                    getString(R.string.video_untitled)
                }
                val subtitle = listOf(state.creator, state.platform)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                binding.statusSubtitle.text = subtitle
                binding.statusSubtitle.isVisible = subtitle.isNotBlank()

                val percent = state.progress.toInt()
                binding.progressIndicator.isVisible = true
                binding.progressIndicator.isIndeterminate = false
                binding.progressIndicator.setProgressCompat(percent, true)
                binding.statusProgressText.text = getString(
                    R.string.status_progress_detail,
                    percent,
                    formatEta(requireContext(), state.etaSeconds),
                )
                binding.statusProgressText.isVisible = true
                binding.cancelButton.isVisible = true
            }

            is DownloadUiState.Success -> {
                loadedThumbnailUrl = null
                binding.statusIcon.setImageResource(R.drawable.ic_check_circle)
                binding.statusIcon.setColorFilter(success)
                binding.statusTitle.setText(
                    if (state.alreadyExisted) {
                        R.string.status_exists_title
                    } else {
                        R.string.status_saved_title
                    },
                )
                val subtitle = listOf(state.video.creator, state.video.platform)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                binding.statusSubtitle.text = subtitle
                binding.statusSubtitle.isVisible = subtitle.isNotBlank()

                binding.statusDetail.text = state.video.title
                binding.statusDetail.isVisible = state.video.title.isNotBlank()
                binding.linkEdit.setText("")
                binding.viewLibraryButton.setText(
                    if (state.alreadyExisted) {
                        R.string.view_saved_video
                    } else {
                        R.string.view_video
                    },
                )
                binding.viewLibraryButton.isVisible = true
            }

            is DownloadUiState.Interrupted -> {
                loadedThumbnailUrl = null
                binding.statusIcon.setImageResource(R.drawable.ic_error)
                binding.statusIcon.setColorFilter(neutral)
                binding.statusTitle.setText(R.string.status_interrupted_title)
                binding.statusSubtitle.text = state.title
                binding.statusSubtitle.isVisible = state.title.isNotBlank()
                binding.statusDetail.setText(R.string.status_interrupted_detail)
                binding.statusDetail.isVisible = true
                binding.retryButton.isVisible = true
            }

            DownloadUiState.Cancelled -> {
                loadedThumbnailUrl = null
                binding.statusIcon.setImageResource(R.drawable.ic_error)
                binding.statusIcon.setColorFilter(neutral)
                binding.statusTitle.setText(R.string.status_cancelled_title)
                binding.retryButton.isVisible = true
            }

            is DownloadUiState.Error -> {
                loadedThumbnailUrl = null
                binding.statusIcon.setImageResource(R.drawable.ic_error)
                binding.statusIcon.setColorFilter(if (state.retryAfterSetup) primary else error)
                binding.statusTitle.setText(
                    when {
                        state.retryAfterSetup -> R.string.status_session_saved_title

                        state.recovery == DownloadRecovery.SETUP_YOUTUBE ||
                            state.recovery == DownloadRecovery.SIGN_IN_INSTAGRAM ||
                            state.recovery == DownloadRecovery.SIGN_IN_X ->
                            R.string.status_session_required_title

                        state.recovery == DownloadRecovery.SOURCE_UNAVAILABLE ->
                            R.string.status_unavailable_title

                        else -> R.string.status_error_title
                    },
                )
                binding.statusDetail.text = if (state.retryAfterSetup) {
                    getString(R.string.status_session_saved_detail)
                } else {
                    state.message
                }
                binding.statusDetail.isVisible = true

                binding.retryButton.isVisible = state.retryable || state.retryAfterSetup
                binding.retryButton.setText(
                    if (state.retryAfterSetup) R.string.retry_this_video else R.string.retry,
                )

                // 会话已保存时把注意力集中在“重试这个视频”，避免重复设置。
                val recoveryLabel = if (state.retryAfterSetup) null else {
                    when (state.recovery) {
                        DownloadRecovery.SETUP_YOUTUBE -> R.string.set_up_youtube_access
                        DownloadRecovery.SIGN_IN_INSTAGRAM -> R.string.sign_in_instagram
                        DownloadRecovery.SIGN_IN_X -> R.string.sign_in_x
                        DownloadRecovery.OPEN_PLATFORM_SETTINGS -> R.string.open_platform_settings
                        else -> null
                    }
                }
                binding.recoveryButton.isVisible = recoveryLabel != null
                recoveryLabel?.let(binding.recoveryButton::setText)
            }
        }
    }

    private fun loadThumbnail(url: String) {
        if (url == loadedThumbnailUrl) return
        loadedThumbnailUrl = url
        val imageLoader = (requireContext().applicationContext as VdlApp).imageLoader
        binding.statusThumbnail.load(url, imageLoader) {
            crossfade(true)
            placeholder(R.drawable.bg_video_placeholder)
            error(R.drawable.bg_video_placeholder)
        }
    }

    override fun onDestroyView() {
        loadedThumbnailUrl = null
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val KEY_PENDING_SIGN_IN_URL = "pending_sign_in_url"
    }
}
