package com.vdl.android.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.TimelineGrouping
import com.vdl.android.databinding.FragmentTimelineBinding
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.ShareUtils
import kotlinx.coroutines.launch

/**
 * 时间轴：按下载日期倒序展示本机视频，每行可直接分享。
 * 数据与视频库共用 [DownloadViewModel]，因此新下载完成或删除后无需手动刷新。
 */
class TimelineFragment : Fragment() {

    private var _binding: FragmentTimelineBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DownloadViewModel by activityViewModels()
    private lateinit var adapter: TimelineAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentTimelineBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = TimelineAdapter(onPlay = ::playVideo, onShare = ::shareVideo)
        binding.timelineList.layoutManager = LinearLayoutManager(requireContext())
        binding.timelineList.adapter = adapter
        binding.timelineList.setHasFixedSize(false)
        binding.timelineList.itemAnimator = null

        binding.swipeRefresh.setColorSchemeResources(R.color.vdl_primary)
        binding.swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.vdl_surface)
        binding.swipeRefresh.setOnRefreshListener { viewModel.refreshAll() }

        binding.emptyAction.setOnClickListener {
            (requireActivity() as MainActivity).openDownloadTab()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.entries.collect { render(it) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshing.collect { binding.swipeRefresh.isRefreshing = it }
            }
        }
    }

    override fun onDestroyView() {
        binding.timelineList.adapter = null
        _binding = null
        super.onDestroyView()
    }

    private fun render(entries: List<LibraryEntry>) {
        val days = TimelineGrouping.group(entries)
        val count = days.sumOf { it.entries.size }
        adapter.submitDays(days)
        binding.emptyState.isVisible = count == 0
        binding.summaryText.text = if (count == 0) {
            getString(R.string.timeline_summary)
        } else {
            getString(R.string.timeline_summary_count, count)
        }
    }

    private fun playVideo(entry: LibraryEntry) {
        val local = entry.local?.takeIf { it.hasSource } ?: return
        runCatching {
            ShareUtils.play(requireContext(), local)
        }.onFailure {
            Snackbar.make(binding.root, R.string.no_player, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun shareVideo(entry: LibraryEntry) {
        val local = entry.local?.takeIf { it.hasSource } ?: return
        runCatching {
            ShareUtils.share(requireContext(), local)
        }.onFailure {
            Snackbar.make(
                binding.root,
                getString(R.string.share_failed, it.message.orEmpty()),
                Snackbar.LENGTH_LONG,
            ).show()
        }
    }
}
