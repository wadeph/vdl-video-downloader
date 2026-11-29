package com.vdl.android.ui

import android.content.ClipboardManager
import android.content.Context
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.VdlApp
import com.vdl.android.data.BatchPreview
import com.vdl.android.databinding.FragmentDownloadBinding
import com.vdl.android.download.DownloadQueueUiState
import com.vdl.android.download.DownloadUiState
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.formatEta
import kotlinx.coroutines.launch

class DownloadFragment : Fragment() {

    private var _binding: FragmentDownloadBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DownloadViewModel by activityViewModels()

    private lateinit var queueAdapter: QueueAdapter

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
        queueAdapter = QueueAdapter(
            onRemove = viewModel::removeQueued,
            onRetry = viewModel::retryQueued,
        )
        binding.queueList.adapter = queueAdapter
        binding.queueList.itemAnimator = null
        binding.resumeButton.setOnClickListener { viewModel.resumeQueue() }

        setupInput()
        setupActions()
        observeState()
    }

    private fun consumeSharedLink(url: String) {
        val busy = viewModel.state.value.let {
            it is DownloadUiState.Preparing || it is DownloadUiState.Downloading
        }
        if (!busy) {
            binding.linkEdit.setText(url)
            binding.linkEdit.setSelection(url.length)
        } else {
            Snackbar.make(binding.root, R.string.queue_added_message, Snackbar.LENGTH_SHORT).show()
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
        binding.openAccountButton.setOnClickListener {
            (requireActivity() as MainActivity).openMyTab()
        }
    }

    /**
     * 单链接保持原来的快速路径；多链接先展示预览，确认后整批加入队列。
     * 预览会标注重复与不支持的链接，但不会丢弃有效链接。
     */
    private fun submit() {
        val input = binding.linkEdit.text?.toString().orEmpty()
        if (input.isBlank()) {
            hideKeyboard()
            viewModel.startDownload(input)
            return
        }

        val preview = viewModel.previewBatch(input)
        when {
            preview.links.size == 1 && preview.duplicates == 0 && preview.unsupported == 0 -> {
                hideKeyboard()
                binding.linkEdit.setText("")
                viewModel.startDownload(input)
            }

            preview.links.isEmpty() -> {
                hideKeyboard()
                showBatchMessage(preview)
            }

            else -> {
                hideKeyboard()
                showBatchPreviewDialog(preview)
            }
        }
    }

    private fun showBatchMessage(preview: BatchPreview) {
        val message = when {
            preview.errors.isNotEmpty() ->
                LinkTexts.error(requireContext(), preview.errors.first())

            preview.duplicates > 0 -> getString(R.string.queue_duplicate_message)
            else -> getString(R.string.link_error_empty_input)
        }
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    private fun showBatchPreviewDialog(preview: BatchPreview) {
        val links = preview.links.joinToString("\n") { link ->
            "• ${LinkTexts.kind(requireContext(), link.kind)} · ${link.url}"
        }
        val counts = getString(
            R.string.queue_batch_preview_counts,
            preview.links.size,
            preview.duplicates,
            preview.unsupported,
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.queue_batch_preview_title)
            .setMessage("$links\n\n$counts")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(getString(R.string.queue_add_action, preview.links.size)) { _, _ ->
                binding.linkEdit.setText("")
                viewModel.enqueueBatch(preview.links)
                Snackbar.make(binding.root, R.string.queue_added_message, Snackbar.LENGTH_SHORT)
                    .show()
            }
            .show()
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
                    viewModel.queue.collect { renderQueue(it) }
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

    private fun renderQueue(queue: DownloadQueueUiState) {
        queueAdapter.submitList(queue.items)
        binding.queueSection.isVisible = queue.items.isNotEmpty()
        binding.resumeCard.isVisible = queue.resumeRequired
        if (queue.resumeRequired) {
            binding.resumeDetail.text = getString(
                R.string.queue_resume_detail,
                queue.unfinishedCount,
            )
        }
        binding.queueTitle.text = getString(R.string.queue_section_title, queue.items.size)
    }

    private fun render(state: DownloadUiState) {
        val busy = state is DownloadUiState.Preparing || state is DownloadUiState.Downloading

        // 下载期间仍可继续粘贴并加入队列，因此输入区保持可用。
        binding.linkInput.isEnabled = true
        binding.pasteButton.isEnabled = true
        binding.downloadButton.isEnabled = true
        binding.downloadButton.setText(
            if (busy) R.string.download_add_to_queue else R.string.start_download,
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
                binding.viewLibraryButton.setText(
                    if (state.alreadyExisted) {
                        R.string.view_saved_video
                    } else {
                        R.string.view_video
                    },
                )
                binding.viewLibraryButton.isVisible = true
            }

            DownloadUiState.Cancelled -> {
                loadedThumbnailUrl = null
                binding.statusIcon.setImageResource(R.drawable.ic_error)
                binding.statusIcon.setColorFilter(neutral)
                binding.statusTitle.setText(R.string.status_cancelled_title)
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
        binding.queueList.adapter = null
        super.onDestroyView()
        _binding = null
    }
}
