package com.vdl.android.ui

import android.content.Intent
import android.net.Uri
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
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.AccountActivity
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.SocialListActivity
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.FeedPost
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.TimelineGrouping
import com.vdl.android.databinding.FragmentTimelineBinding
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.ShareUtils
import kotlinx.coroutines.launch

/**
 * 时间轴：两种视图。
 * - 我的下载：按日期分组展示本机视频，可直接分享文件。
 * - 关注动态：关注的人下载并分享的视频，点开原帖。
 */
class TimelineFragment : Fragment() {

    private var _binding: FragmentTimelineBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DownloadViewModel by activityViewModels()
    private val social by lazy { SocialRepository.get(requireContext()) }

    private lateinit var mineAdapter: TimelineAdapter
    private lateinit var feedAdapter: FeedAdapter

    private var mode = Mode.MINE
    private var mineDays: List<TimelineGrouping.Day> = emptyList()
    private var feedPosts: List<FeedPost> = emptyList()
    private var signedIn = false
    private var feedConfigured = true
    private var feedLoading = false
    private var feedError: String = ""

    private enum class Mode { MINE, FOLLOWING }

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

        mineAdapter = TimelineAdapter(onPlay = ::playVideo, onShare = ::shareVideo)
        feedAdapter = FeedAdapter(showDelete = false, onOpen = ::openOriginal)
        binding.timelineList.layoutManager = LinearLayoutManager(requireContext())
        binding.timelineList.adapter = mineAdapter
        binding.timelineList.itemAnimator = null

        // 左右滑动按页面位置切换；具体方向见 handleSwipe()。
        binding.root.onHorizontalSwipe = ::handleSwipe

        binding.modeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            mode = if (checkedId == R.id.chip_following) Mode.FOLLOWING else Mode.MINE
            render()
        }

        binding.swipeRefresh.setColorSchemeResources(R.color.vdl_primary)
        binding.swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.vdl_surface)
        binding.swipeRefresh.setOnRefreshListener {
            if (mode == Mode.MINE) {
                viewModel.refreshAll()
            } else {
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { social.refreshProfile() }
                    social.refreshFeed()
                }
            }
        }

        binding.timelineList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (mode != Mode.FOLLOWING || dy <= 0) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                if (layoutManager.findLastVisibleItemPosition() >=
                    (recyclerView.adapter?.itemCount ?: 0) - 3
                ) {
                    viewLifecycleOwner.lifecycleScope.launch { social.loadMoreFeed() }
                }
            }
        })

        binding.emptyAction.setOnClickListener { onEmptyAction() }

        observeData()
        render()
    }

    override fun onResume() {
        super.onResume()
        // 外部删除的视频不应继续出现在时间轴中。
        viewModel.refreshVideos()
    }

    override fun onDestroyView() {
        binding.root.onHorizontalSwipe = null
        binding.timelineList.adapter = null
        _binding = null
        super.onDestroyView()
    }

    /**
     * 标准翻页方向（向左滑进入右侧页面，向右滑返回左侧页面）：
     * 「关注动态」向左滑进入「我的下载」，向右滑无响应；
     * 「我的下载」向左滑切到「下载」Tab，向右滑返回「关注动态」。
     */
    private fun handleSwipe(rightward: Boolean) {
        when {
            mode == Mode.MINE && rightward ->
                binding.modeGroup.check(R.id.chip_following)

            mode == Mode.MINE ->
                (requireActivity() as MainActivity).openDownloadTab()

            !rightward ->
                binding.modeGroup.check(R.id.chip_mine)
        }
    }

    private fun observeData() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.entries.collect { entries ->
                    // 时间轴只展示可播放/可分享的本机视频；缺失条目在视频库中处理。
                    mineDays = TimelineGrouping.group(entries.filter { it.offlineAvailable })
                    if (mode == Mode.MINE) render()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refreshing.collect { refreshing ->
                    binding.swipeRefresh.isRefreshing = refreshing
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                social.account.collect { account ->
                    signedIn = account != null
                    if (mode == Mode.FOLLOWING) render()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                social.feed.collect { posts ->
                    feedPosts = posts
                    if (mode == Mode.FOLLOWING) render()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                social.feedLoading.collect { loading ->
                    feedLoading = loading
                    binding.loadingBar.isVisible = loading && mode == Mode.FOLLOWING
                    if (mode == Mode.FOLLOWING) render()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                social.feedError.collect { error ->
                    feedError = error?.let { CloudTexts.error(requireContext(), it) }.orEmpty()
                    if (mode == Mode.FOLLOWING) render()
                }
            }
        }
    }

    private fun render() {
        feedConfigured = social.isConfigured
        val showingFeed = mode == Mode.FOLLOWING
        binding.timelineList.adapter = if (showingFeed) feedAdapter else mineAdapter
        if (showingFeed) {
            feedAdapter.submitList(feedPosts)
        } else {
            mineAdapter.submitDays(mineDays)
        }

        val mineCount = mineDays.sumOf { it.entries.size }
        binding.summaryText.text = when {
            showingFeed -> getString(R.string.timeline_summary_following, feedPosts.size)
            mineCount == 0 -> getString(R.string.timeline_summary)
            else -> getString(R.string.timeline_summary_count, mineCount)
        }

        val showEmpty = if (showingFeed) {
            !feedLoading && feedPosts.isEmpty()
        } else {
            mineCount == 0
        }
        binding.emptyState.isVisible = showEmpty
        if (showEmpty) renderEmptyState(showingFeed)
    }

    private fun renderEmptyState(showingFeed: Boolean) {
        if (!showingFeed) {
            binding.emptyTitle.setText(R.string.timeline_empty_title)
            binding.emptySubtitle.setText(R.string.timeline_empty_subtitle)
            binding.emptyAction.setText(R.string.go_download)
            binding.emptyAction.isVisible = true
            return
        }
        when {
            !signedIn -> {
                binding.emptyTitle.setText(R.string.feed_empty_signed_out_title)
                binding.emptySubtitle.setText(R.string.feed_empty_signed_out_subtitle)
                binding.emptyAction.setText(R.string.feed_sign_in)
                binding.emptyAction.isVisible = true
            }

            !feedConfigured || feedError.isNotBlank() -> {
                binding.emptyTitle.setText(R.string.feed_empty_error_title)
                binding.emptySubtitle.text = feedError.ifBlank {
                    getString(R.string.cloud_error_not_configured)
                }
                binding.emptyAction.setText(R.string.retry)
                binding.emptyAction.isVisible = true
            }

            else -> {
                binding.emptyTitle.setText(R.string.feed_empty_title)
                binding.emptySubtitle.setText(R.string.feed_empty_subtitle)
                binding.emptyAction.setText(R.string.feed_find_people)
                binding.emptyAction.isVisible = true
            }
        }
    }

    private fun onEmptyAction() {
        if (mode == Mode.MINE) {
            (requireActivity() as MainActivity).openDownloadTab()
            return
        }
        when {
            !signedIn -> startActivity(Intent(requireContext(), AccountActivity::class.java))
            !feedConfigured || feedError.isNotBlank() -> {
                viewLifecycleOwner.lifecycleScope.launch { social.refreshFeed() }
            }

            else -> startActivity(SocialListActivity.searchIntent(requireContext()))
        }
    }

    private fun openOriginal(post: FeedPost) {
        val url = post.webpageUrl.takeIf { it.startsWith("http") } ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Snackbar.make(binding.root, R.string.open_original_failed, Snackbar.LENGTH_SHORT).show()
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
