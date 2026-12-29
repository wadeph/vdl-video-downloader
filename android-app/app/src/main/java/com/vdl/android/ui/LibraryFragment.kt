package com.vdl.android.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.CookieText
import com.vdl.android.data.DateFilter
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.VideoFilter
import com.vdl.android.databinding.DialogFilterBinding
import com.vdl.android.databinding.DialogMissingVideoBinding
import com.vdl.android.databinding.FragmentLibraryBinding
import com.vdl.android.download.DownloadUiState
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.ShareUtils
import com.vdl.android.util.formatFileSize
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class LibraryFragment : Fragment() {

    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DownloadViewModel by activityViewModels()
    private lateinit var adapter: VideoAdapter

    private var allVideos: List<LibraryEntry> = emptyList()
    private var query: String = ""
    private var platformFilter: String? = null
    private var currentFilter: DateFilter = DateFilter.ALL
    private var specificDate: LocalDate? = null
    private var searchBarVisible = true
    private var searchScrollAccum = 0

    private val social by lazy { SocialRepository.get(requireContext()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentFilter = savedInstanceState?.getString(KEY_FILTER)
            ?.let { runCatching { DateFilter.valueOf(it) }.getOrNull() }
            ?: DateFilter.ALL
        specificDate = savedInstanceState?.getString(KEY_DATE)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (specificDate != null) currentFilter = DateFilter.SPECIFIC
        query = savedInstanceState?.getString(KEY_QUERY).orEmpty()
        platformFilter = savedInstanceState?.getString(KEY_PLATFORM)
            ?.takeIf { it.isNotBlank() }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = VideoAdapter(
            onPlay = ::playVideo,
            onMore = ::showVideoMenu,
        )
        binding.videoGrid.layoutManager =
            GridLayoutManager(requireContext(), calculateSpanCount())
        binding.videoGrid.adapter = adapter
        binding.videoGrid.setHasFixedSize(true)

        binding.swipeRefresh.setColorSchemeResources(R.color.vdl_primary)
        binding.swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.vdl_surface)
        binding.swipeRefresh.setOnRefreshListener { viewModel.refreshAll() }

        binding.emptyAction.setOnClickListener {
            (requireActivity() as MainActivity).openDownloadTab()
        }

        setupSearch()
        binding.filterButton.setOnClickListener { showFilterDialog() }
        updateFilterButton()
        observeData()
        applyFilter()
    }

    override fun onResume() {
        super.onResume()
        // 文件可能已在文件管理器/相册中被删除，重新扫描以显示灰色缺失卡片。
        viewModel.refreshVideos()
        // 回到页面时恢复搜索栏，避免用户找不到入口。
        setSearchBarVisible(true, animated = false)
    }

    private fun setupSearch() {
        if (query.isNotBlank()) {
            binding.searchEdit.setText(query)
            binding.searchEdit.setSelection(query.length)
        }
        binding.searchEdit.doAfterTextChanged { text ->
            query = text?.toString().orEmpty()
            applyFilter()
        }
        binding.videoGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy == 0) return
                if (binding.searchEdit.hasFocus()) {
                    searchScrollAccum = 0
                    return
                }
                if ((dy > 0 && searchScrollAccum < 0) || (dy < 0 && searchScrollAccum > 0)) {
                    searchScrollAccum = 0
                }
                searchScrollAccum += dy
                when {
                    searchScrollAccum > 24 &&
                        searchBarVisible &&
                        recyclerView.canScrollVertically(1) -> {
                        setSearchBarVisible(false)
                        searchScrollAccum = 0
                    }

                    searchScrollAccum < -24 && !searchBarVisible -> {
                        setSearchBarVisible(true)
                        searchScrollAccum = 0
                    }

                    !recyclerView.canScrollVertically(-1) && !searchBarVisible -> {
                        setSearchBarVisible(true)
                        searchScrollAccum = 0
                    }
                }
            }
        })
    }

    /** 向下滚动时收起搜索栏，向上滚动时恢复，给视频网格腾出空间。 */
    private fun setSearchBarVisible(visible: Boolean, animated: Boolean = true) {
        if (searchBarVisible == visible) return
        searchBarVisible = visible
        searchScrollAccum = 0
        if (animated) {
            TransitionManager.beginDelayedTransition(
                binding.root,
                AutoTransition().setDuration(180),
            )
        }
        binding.searchInput.isVisible = visible
    }

    private fun showFilterDialog() {
        val content = DialogFilterBinding.inflate(layoutInflater)
        var selectedPlatform = platformFilter
        var selectedDate = currentFilter
        var selectedSpecific = specificDate

        content.platformChips.check(
            when (platformFilter) {
                CookieText.PLATFORM_YOUTUBE -> R.id.platform_youtube
                CookieText.PLATFORM_INSTAGRAM -> R.id.platform_instagram
                CookieText.PLATFORM_X -> R.id.platform_x
                else -> R.id.platform_all
            },
        )
        if (currentFilter == DateFilter.SPECIFIC) {
            content.dateChips.clearCheck()
            content.specificDateButton.text = specificDate?.let {
                getString(R.string.filter_specific_date_active, it.monthValue, it.dayOfMonth)
            } ?: getString(R.string.filter_specific_date)
        } else {
            content.dateChips.check(
                when (currentFilter) {
                    DateFilter.TODAY -> R.id.date_today
                    DateFilter.LAST_7_DAYS -> R.id.date_week
                    DateFilter.LAST_30_DAYS -> R.id.date_month
                    else -> R.id.date_all
                },
            )
        }

        content.platformChips.setOnCheckedStateChangeListener { _, checkedIds ->
            selectedPlatform = when (checkedIds.firstOrNull()) {
                R.id.platform_youtube -> CookieText.PLATFORM_YOUTUBE
                R.id.platform_instagram -> CookieText.PLATFORM_INSTAGRAM
                R.id.platform_x -> CookieText.PLATFORM_X
                else -> null
            }
        }
        content.dateChips.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.date_today -> {
                    selectedDate = DateFilter.TODAY
                    selectedSpecific = null
                }
                R.id.date_week -> {
                    selectedDate = DateFilter.LAST_7_DAYS
                    selectedSpecific = null
                }
                R.id.date_month -> {
                    selectedDate = DateFilter.LAST_30_DAYS
                    selectedSpecific = null
                }
                R.id.date_all -> {
                    selectedDate = DateFilter.ALL
                    selectedSpecific = null
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.filter)
            .setView(content.root)
            .setNegativeButton(R.string.filter_reset) { _, _ -> resetFilters() }
            .setPositiveButton(R.string.filter_done) { _, _ ->
                platformFilter = selectedPlatform
                currentFilter = selectedDate
                specificDate = selectedSpecific
                updateFilterButton()
                applyFilter()
            }
            .create()

        content.specificDateButton.setOnClickListener {
            dialog.dismiss()
            showDatePicker()
        }
        dialog.show()
    }

    private fun resetFilters() {
        platformFilter = null
        currentFilter = DateFilter.ALL
        specificDate = null
        updateFilterButton()
        applyFilter()
    }

    private fun showDatePicker() {
        val selection = specificDate
            ?.atStartOfDay(ZoneOffset.UTC)
            ?.toInstant()
            ?.toEpochMilli()
            ?: MaterialDatePicker.todayInUtcMilliseconds()

        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.select_date)
            .setSelection(selection)
            .build()

        picker.addOnPositiveButtonClickListener { millis ->
            specificDate = Instant.ofEpochMilli(millis)
                .atZone(ZoneOffset.UTC)
                .toLocalDate()
            currentFilter = DateFilter.SPECIFIC
            updateFilterButton()
            applyFilter()
        }
        picker.show(childFragmentManager, DATE_PICKER_TAG)
    }

    private fun updateFilterButton() {
        val labels = mutableListOf<String>()
        platformFilter?.takeIf { it.isNotBlank() }?.let(labels::add)
        when (currentFilter) {
            DateFilter.TODAY -> labels += getString(R.string.filter_today)
            DateFilter.LAST_7_DAYS -> labels += getString(R.string.filter_week)
            DateFilter.LAST_30_DAYS -> labels += getString(R.string.filter_month)
            DateFilter.SPECIFIC -> specificDate?.let {
                labels += getString(
                    R.string.filter_specific_date_active,
                    it.monthValue,
                    it.dayOfMonth,
                )
            }
            DateFilter.ALL -> Unit
        }
        binding.filterButton.text =
            if (labels.isEmpty()) getString(R.string.filter) else labels.joinToString(" · ")
    }

    private fun observeData() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.entries.collect { videos ->
                        allVideos = videos
                        applyFilter()
                    }
                }
                launch {
                    viewModel.refreshing.collect { refreshing ->
                        binding.swipeRefresh.isRefreshing = refreshing
                    }
                }
                launch {
                    viewModel.messages.collect { message ->
                        Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun applyFilter() {
        val filtered = VideoFilter.filterEntries(
            videos = allVideos,
            filter = currentFilter,
            specificDate = specificDate,
            query = query,
            platform = platformFilter,
        )
        adapter.submitList(filtered)

        val empty = filtered.isEmpty()
        binding.videoGrid.isVisible = !empty
        binding.emptyState.isVisible = empty
        binding.emptyAction.isVisible = allVideos.isEmpty()
        binding.emptyTitle.setText(
            if (allVideos.isEmpty()) R.string.empty_title else R.string.empty_filtered_title,
        )
        binding.emptySubtitle.setText(
            if (allVideos.isEmpty()) R.string.empty_subtitle else R.string.empty_filtered_subtitle,
        )

        val totalSize = allVideos.sumOf { it.sizeBytes }
        binding.countText.text = if (filtered.size == allVideos.size) {
            getString(
                R.string.library_summary,
                allVideos.size,
                formatFileSize(requireContext(), totalSize),
            )
        } else {
            getString(
                R.string.library_summary_filtered,
                filtered.size,
                allVideos.size,
                formatFileSize(requireContext(), totalSize),
            )
        }
    }

    private fun playVideo(item: LibraryEntry) {
        if (!item.offlineAvailable) {
            showMissingVideoDialog(item)
            return
        }
        runCatching {
            ShareUtils.play(requireContext(), item.local)
        }.onFailure {
            Snackbar.make(binding.root, R.string.no_player, Snackbar.LENGTH_SHORT).show()
        }
    }

    /**
     * 文件被文件管理器/相册删除后的卡片操作：
     * 下载（原链接仍存在时）、删除该记录、取消。
     */
    private fun showMissingVideoDialog(item: LibraryEntry) {
        val hasLink = !item.webpageUrl.isNullOrBlank()
        val content = DialogMissingVideoBinding.inflate(layoutInflater)
        content.missingMessage.text = if (hasLink) {
            getString(R.string.missing_video_message, item.title)
        } else {
            getString(R.string.missing_video_message_no_link, item.title)
        }
        content.missingDownload.isEnabled = hasLink

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(content.root)
            .create()

        content.missingDownload.setOnClickListener {
            dialog.dismiss()
            redownload(item)
        }
        content.missingDelete.setOnClickListener {
            dialog.dismiss()
            viewModel.deleteLocalCopy(item)
        }
        content.missingCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun redownload(item: LibraryEntry) {
        val url = item.webpageUrl
        if (url.isNullOrBlank()) {
            Snackbar.make(binding.root, R.string.missing_link_unavailable, Snackbar.LENGTH_SHORT)
                .show()
            return
        }
        val state = viewModel.state.value
        if (state is DownloadUiState.Preparing || state is DownloadUiState.Downloading) {
            Snackbar.make(binding.root, R.string.download_in_progress, Snackbar.LENGTH_SHORT)
                .show()
            return
        }
        viewModel.startDownload(url)
        (requireActivity() as MainActivity).openDownloadTab()
    }

    private fun shareVideo(item: LibraryEntry) {
        val local = item.local.takeIf { it.hasSource } ?: return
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

    private fun openOriginal(item: LibraryEntry) {
        val url = item.webpageUrl ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Snackbar.make(binding.root, R.string.open_original_failed, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun showVideoMenu(item: LibraryEntry, anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        popup.menuInflater.inflate(R.menu.menu_video_item, popup.menu)
        val local = item.local?.takeIf { it.hasSource }
        val signedIn = social.account.value != null

        popup.menu.findItem(R.id.action_share).isVisible = local != null
        popup.menu.findItem(R.id.action_share_followers).isVisible = signedIn && local != null
        popup.menu.findItem(R.id.action_open_original).isVisible =
            !item.webpageUrl.isNullOrBlank()
        popup.menu.findItem(R.id.action_delete).isVisible = true

        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_share -> {
                    shareVideo(item)
                    true
                }
                R.id.action_open_original -> {
                    openOriginal(item)
                    true
                }
                R.id.action_share_followers -> {
                    viewModel.shareToFollowers(item)
                    true
                }
                R.id.action_delete -> {
                    confirmDeleteLocal(item)
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun confirmDeleteLocal(item: LibraryEntry) {
        val missing = !item.offlineAvailable
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(
                if (missing) R.string.missing_remove_title else R.string.delete_video_title,
            )
            .setMessage(
                if (missing) {
                    getString(R.string.missing_remove_message, item.title)
                } else {
                    getString(R.string.delete_video_message, item.title)
                },
            )
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewModel.deleteLocalCopy(item)
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(requireContext(), R.color.vdl_error))
        }
        dialog.show()
    }

    private fun calculateSpanCount(): Int = when {
        resources.configuration.screenWidthDp >= 840 -> 5
        resources.configuration.screenWidthDp >= 600 -> 4
        resources.configuration.screenWidthDp >= 480 -> 3
        else -> 2
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_FILTER, currentFilter.name)
        outState.putString(KEY_DATE, specificDate?.toString())
        outState.putString(KEY_QUERY, query)
        outState.putString(KEY_PLATFORM, platformFilter.orEmpty())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        binding.videoGrid.adapter = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val KEY_FILTER = "filter"
        private const val KEY_DATE = "date"
        private const val KEY_QUERY = "query"
        private const val KEY_PLATFORM = "platform"
        private const val DATE_PICKER_TAG = "date_picker"
    }
}
