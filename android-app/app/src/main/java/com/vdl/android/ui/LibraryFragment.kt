package com.vdl.android.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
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
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.AccountActivity
import com.vdl.android.CloudPlayerActivity
import com.vdl.android.MainActivity
import com.vdl.android.R
import com.vdl.android.auth.AuthUser
import com.vdl.android.cloud.CloudError
import com.vdl.android.cloud.CloudLibrary
import com.vdl.android.cloud.CloudSyncStatus
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.data.CookieText
import com.vdl.android.data.DateFilter
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.VideoFilter
import com.vdl.android.databinding.DialogFilterBinding
import com.vdl.android.databinding.FragmentLibraryBinding
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.util.ShareUtils
import com.vdl.android.util.formatFileSize
import com.vdl.android.util.formatVideoCount
import kotlinx.coroutines.flow.combine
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

    private var cloudCardHeight = 0
    private var cloudCardTopMargin = 0
    private var cloudCardHidden = false
    private var cloudCardAnimator: ValueAnimator? = null
    private var scrollDownDistance = 0
    private var scrollUpDistance = 0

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
            onRetryUpload = viewModel::retryUpload,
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
        binding.cloudAction.setOnClickListener { openAccount() }
        binding.cloudCard.setOnClickListener { openAccount() }
        setupCloudCardScrollBehavior()

        setupSearch()
        binding.filterButton.setOnClickListener { showFilterDialog() }
        updateFilterButton()
        observeData()
        applyFilter()
    }

    private fun openAccount() {
        if (!viewModel.cloudConfigured()) return
        startActivity(Intent(requireContext(), AccountActivity::class.java))
    }

    private val cloudCardScrollSlop: Int
        get() = (CLOUD_CARD_SCROLL_SLOP_DP * resources.displayMetrics.density).toInt()

    private fun setupCloudCardScrollBehavior() {
        binding.cloudCard.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val params = view.layoutParams as ViewGroup.MarginLayoutParams
            if (!cloudCardHidden && params.height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                cloudCardHeight = view.height
                cloudCardTopMargin = params.topMargin
            }
        }
        binding.videoGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0) {
                    scrollDownDistance += dy
                    scrollUpDistance = 0
                    if (scrollDownDistance >= cloudCardScrollSlop) hideCloudCard()
                } else if (dy < 0) {
                    scrollUpDistance -= dy
                    scrollDownDistance = 0
                    if (scrollUpDistance >= cloudCardScrollSlop) showCloudCard()
                }
            }
        })
    }

    private fun hideCloudCard() {
        if (cloudCardHidden) return
        cloudCardHidden = true
        scrollDownDistance = 0
        animateCloudCard(expand = false)
    }

    private fun showCloudCard() {
        if (!cloudCardHidden) return
        cloudCardHidden = false
        scrollUpDistance = 0
        animateCloudCard(expand = true)
    }

    private fun animateCloudCard(expand: Boolean) {
        cloudCardAnimator?.cancel()
        val card = binding.cloudCard
        val params = card.layoutParams as ViewGroup.MarginLayoutParams
        val startHeight = card.height
        val endHeight = if (expand) cloudCardHeight else 0
        val startMargin = params.topMargin
        val endMargin = if (expand) cloudCardTopMargin else 0
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CLOUD_CARD_ANIMATION_MILLIS
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { animation ->
                val progress = animation.animatedFraction
                params.height = (startHeight + (endHeight - startHeight) * progress).toInt()
                params.topMargin = (startMargin + (endMargin - startMargin) * progress).toInt()
                card.alpha = if (expand) progress else 1f - progress
                card.layoutParams = params
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (cloudCardHidden) {
                        card.alpha = 0f
                    } else {
                        params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        params.topMargin = cloudCardTopMargin
                        card.alpha = 1f
                        card.layoutParams = params
                    }
                }
            })
        }
        cloudCardAnimator = animator
        animator.start()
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
                    combine(
                        viewModel.cloudAccount,
                        viewModel.cloudLibrary,
                        viewModel.cloudLoading,
                        viewModel.cloudOffline,
                        viewModel.cloudError,
                    ) { account, library, loading, offline, error ->
                        CloudCardState(account, library, loading, offline, error)
                    }.collect(::renderCloudCard)
                }
                launch {
                    viewModel.messages.collect { message ->
                        Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun renderCloudCard(state: CloudCardState) {
        val configured = viewModel.cloudConfigured()
        val signedIn = state.account != null
        binding.cloudAction.isVisible = configured && !signedIn
        binding.cloudCard.isEnabled = configured

        when {
            !configured -> {
                binding.cloudTitle.setText(R.string.cloud_card_unavailable_title)
                binding.cloudSubtitle.setText(R.string.cloud_card_unavailable_subtitle)
                binding.cloudProgress.isVisible = false
            }

            !signedIn -> {
                binding.cloudTitle.setText(R.string.cloud_card_signed_out_title)
                binding.cloudSubtitle.setText(R.string.cloud_card_signed_out_subtitle)
                binding.cloudProgress.isVisible = false
            }

            else -> {
                binding.cloudTitle.text = state.account?.email
                    ?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.cloud_card_signed_in_title)

                val library = state.library
                val usage = library?.usage
                val quota = library?.limits?.userQuotaBytes ?: 0L
                val count = library?.videos?.size ?: 0
                val offlineSuffix = if (state.offline) {
                    "\n" + getString(R.string.cloud_card_offline)
                } else {
                    ""
                }
                binding.cloudSubtitle.text = when {
                    state.loading && library == null ->
                        getString(R.string.cloud_card_syncing)
                    state.error != null && library == null ->
                        CloudTexts.error(requireContext(), state.error) + offlineSuffix
                    usage != null && quota > 0 ->
                        getString(
                            R.string.cloud_usage_summary,
                            formatFileSize(requireContext(), usage.totalBytes),
                            formatFileSize(requireContext(), quota),
                            formatVideoCount(requireContext(), count),
                        ) + offlineSuffix
                    else -> getString(R.string.cloud_card_syncing)
                }

                if (usage != null && quota > 0) {
                    binding.cloudProgress.isVisible = true
                    binding.cloudProgress.isIndeterminate = false
                    val percent = ((usage.totalBytes * 100L) / quota)
                        .toInt()
                        .coerceIn(0, 100)
                    binding.cloudProgress.setProgressCompat(percent, true)
                } else {
                    binding.cloudProgress.isVisible = state.loading
                    binding.cloudProgress.isIndeterminate = true
                }

                if (state.error != null && library != null) {
                    binding.cloudSubtitle.text =
                        CloudTexts.error(requireContext(), state.error) + offlineSuffix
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
        val local = item.local?.takeIf { it.hasSource }
        if (local != null) {
            runCatching {
                ShareUtils.play(requireContext(), local)
            }.onFailure {
                Snackbar.make(binding.root, R.string.no_player, Snackbar.LENGTH_SHORT).show()
            }
            return
        }
        val cloud = item.cloud
        if (cloud == null || !cloud.isAvailable) {
            Snackbar.make(binding.root, R.string.cloud_video_not_ready, Snackbar.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(requireContext(), CloudPlayerActivity::class.java)
                .putExtra(CloudPlayerActivity.EXTRA_VIDEO_ID, cloud.id)
                .putExtra(CloudPlayerActivity.EXTRA_TITLE, item.title),
        )
    }

    private fun shareVideo(item: LibraryEntry) {
        val local = item.local?.takeIf { it.hasSource } ?: return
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
        val cloud = item.cloud
        val signedIn = viewModel.cloudAccount.value != null
        val uploading = item.syncStatus == CloudSyncStatus.UPLOADING

        popup.menu.findItem(R.id.action_share).isVisible = local != null
        popup.menu.findItem(R.id.action_share_followers).isVisible =
            signedIn && cloud?.isAvailable == true
        popup.menu.findItem(R.id.action_open_original).isVisible =
            !item.webpageUrl.isNullOrBlank()
        popup.menu.findItem(R.id.action_backup).isVisible =
            signedIn && local != null && cloud == null && !uploading
        popup.menu.findItem(R.id.action_retry_upload).isVisible =
            local != null && (
                item.syncStatus == CloudSyncStatus.FAILED ||
                    (cloud != null && !cloud.isAvailable && !uploading)
                )
        popup.menu.findItem(R.id.action_download_local).isVisible =
            cloud != null && local == null
        popup.menu.findItem(R.id.action_delete_local).isVisible =
            local != null && cloud != null
        popup.menu.findItem(R.id.action_delete_cloud).isVisible = cloud != null
        popup.menu.findItem(R.id.action_delete).isVisible = local != null && cloud == null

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
                R.id.action_backup, R.id.action_retry_upload -> {
                    viewModel.backupToCloud(item)
                    true
                }
                R.id.action_download_local -> {
                    viewModel.downloadCloudCopy(item)
                    true
                }
                R.id.action_delete_local -> {
                    confirmDeleteLocal(item)
                    true
                }
                R.id.action_delete_cloud -> {
                    confirmDeleteCloud(item)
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
        val cloudKept = item.cloud != null
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(
                if (cloudKept) R.string.delete_local_title else R.string.delete_video_title,
            )
            .setMessage(
                if (cloudKept) {
                    getString(R.string.delete_local_message, item.title)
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

    private fun confirmDeleteCloud(item: LibraryEntry) {
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_cloud_title)
            .setMessage(getString(R.string.delete_cloud_message, item.title))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewModel.deleteCloudVideo(item)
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
        cloudCardAnimator?.cancel()
        cloudCardAnimator = null
        binding.videoGrid.adapter = null
        super.onDestroyView()
        _binding = null
    }

    private data class CloudCardState(
        val account: AuthUser?,
        val library: CloudLibrary?,
        val loading: Boolean,
        val offline: Boolean,
        val error: CloudError?,
    )

    companion object {
        private const val KEY_FILTER = "filter"
        private const val KEY_DATE = "date"
        private const val KEY_QUERY = "query"
        private const val KEY_PLATFORM = "platform"
        private const val DATE_PICKER_TAG = "date_picker"
        private const val CLOUD_CARD_ANIMATION_MILLIS = 200L
        private const val CLOUD_CARD_SCROLL_SLOP_DP = 24
    }
}
