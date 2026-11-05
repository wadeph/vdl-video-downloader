package com.vdl.android.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.SettingsActivity
import com.vdl.android.VdlApp
import com.vdl.android.databinding.FragmentDownloadBinding
import com.vdl.android.download.DownloadUiState
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.formatEta
import kotlinx.coroutines.launch

class DownloadFragment : Fragment() {

    private var _binding: FragmentDownloadBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DownloadViewModel by activityViewModels()

    private var loadedThumbnailUrl: String? = null
    private var pendingSharedLink: String? = null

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
        setupInput()
        setupActions()
        observeState()
        consumePendingSharedLink()
    }

    /** 由分享确认页传入的链接：预填到输入框，并直接开始下载。 */
    fun queueSharedLink(url: String) {
        pendingSharedLink = url
        if (_binding != null) consumePendingSharedLink()
    }

    private fun consumePendingSharedLink() {
        val url = pendingSharedLink ?: return
        pendingSharedLink = null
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
        binding.retryButton.setOnClickListener { viewModel.retry() }
        binding.viewLibraryButton.setOnClickListener {
            (requireActivity() as MainActivity).openLibraryTab()
        }
        binding.settingsButton.setOnClickListener { openSettings() }
        binding.accountButton.setOnClickListener { openSettings() }
        binding.openAccountButton.setOnClickListener { openSettings() }
    }

    private fun openSettings() {
        startActivity(Intent(requireContext(), SettingsActivity::class.java))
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
                viewModel.state.collect { render(it) }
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
        binding.openAccountButton.isVisible = false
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
                binding.statusIcon.setColorFilter(error)
                binding.statusTitle.setText(R.string.status_error_title)
                binding.statusDetail.text = state.message
                binding.statusDetail.isVisible = true
                binding.retryButton.isVisible = state.retryable
                binding.openAccountButton.isVisible = state.needsLogin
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
}
