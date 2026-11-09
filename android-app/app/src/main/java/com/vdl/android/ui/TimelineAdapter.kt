package com.vdl.android.ui

import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.videoFrameMillis
import com.vdl.android.R
import com.vdl.android.VdlApp
import com.vdl.android.data.LibraryEntry
import com.vdl.android.data.TimelineGrouping
import com.vdl.android.databinding.ItemTimelineHeaderBinding
import com.vdl.android.databinding.ItemTimelineVideoBinding
import com.vdl.android.util.formatFileSize
import com.vdl.android.util.formatLikeCount
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** 时间轴的一行：日期分组标题，或一条可分享的视频。 */
sealed interface TimelineRow {
    val key: String

    data class Header(val epochDay: Long, val count: Int) : TimelineRow {
        override val key: String get() = "day-$epochDay"
    }

    data class Video(val entry: LibraryEntry) : TimelineRow {
        override val key: String get() = "video-${entry.key}"
    }
}

/**
 * 时间轴列表：按日期分组展示已下载的视频，每行右侧可直接调用系统分享。
 * 点击整行播放，点击分享图标只分享文件。
 */
class TimelineAdapter(
    private val onPlay: (LibraryEntry) -> Unit,
    private val onShare: (LibraryEntry) -> Unit,
) : ListAdapter<TimelineRow, RecyclerView.ViewHolder>(DiffCallback) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is TimelineRow.Header -> TYPE_HEADER
        is TimelineRow.Video -> TYPE_VIDEO
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(ItemTimelineHeaderBinding.inflate(inflater, parent, false))
        } else {
            VideoHolder(ItemTimelineVideoBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is TimelineRow.Header -> (holder as HeaderHolder).bind(row)
            is TimelineRow.Video -> (holder as VideoHolder).bind(row.entry)
        }
    }

    internal fun submitDays(days: List<TimelineGrouping.Day>) {
        submitList(
            buildList {
                days.forEach { day ->
                    add(TimelineRow.Header(day.epochDay, day.entries.size))
                    day.entries.forEach { add(TimelineRow.Video(it)) }
                }
            },
        )
    }

    private class HeaderHolder(
        private val binding: ItemTimelineHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: TimelineRow.Header) {
            val context = binding.root.context
            binding.dayLabel.text = context.getString(
                R.string.timeline_day_header,
                dayLabel(row.epochDay),
                row.count,
            )
        }

        /** 今天 / 昨天使用本地化文案，更早的日期跟随系统区域格式。 */
        private fun dayLabel(epochDay: Long): String {
            val context = binding.root.context
            val today = LocalDate.now()
            return when (epochDay) {
                today.toEpochDay() -> context.getString(R.string.timeline_today)
                today.minusDays(1).toEpochDay() -> context.getString(R.string.timeline_yesterday)
                else -> {
                    val millis = LocalDate.ofEpochDay(epochDay)
                        .atStartOfDay(ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli()
                    DateFormat.getMediumDateFormat(context).format(Date(millis))
                }
            }
        }
    }

    private inner class VideoHolder(
        private val binding: ItemTimelineVideoBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: LibraryEntry) {
            val context = binding.root.context
            val secondary = listOf(entry.creator, entry.platform)
                .filter { it.isNotBlank() && it != entry.title }
                .joinToString(" · ")
            val likes = entry.likeCount.takeIf { it > 0L }
                ?.let { formatLikeCount(context, it) }
                .orEmpty()

            binding.title.text = entry.title
            binding.secondary.text = secondary
            binding.secondary.visibility = if (secondary.isBlank()) {
                android.view.View.GONE
            } else {
                android.view.View.VISIBLE
            }
            binding.meta.text = formatFileSize(context, entry.sizeBytes)
            binding.likeCount.visibility = if (likes.isBlank()) {
                android.view.View.GONE
            } else {
                android.view.View.VISIBLE
            }
            binding.likeCount.text = likes

            binding.shareButton.contentDescription =
                context.getString(R.string.timeline_share, entry.title)
            binding.root.contentDescription =
                context.getString(R.string.timeline_play, entry.title)

            val local = entry.local
            val imageLoader = (context.applicationContext as VdlApp).imageLoader
            if (local != null && local.hasSource) {
                val cacheKey = "${local.storageKey}:${entry.timestamp}"
                binding.thumbnail.load(
                    local.uri?.let(android.net.Uri::parse) ?: local.file,
                    imageLoader,
                ) {
                    memoryCacheKey(cacheKey)
                    diskCacheKey(cacheKey)
                    videoFrameMillis(1_000L)
                    crossfade(true)
                    placeholder(R.drawable.bg_video_placeholder)
                    error(R.drawable.bg_video_placeholder)
                }
            } else if (!entry.thumbnailUrl.isNullOrBlank()) {
                binding.thumbnail.load(entry.thumbnailUrl, imageLoader) {
                    crossfade(true)
                    placeholder(R.drawable.bg_video_placeholder)
                    error(R.drawable.bg_video_placeholder)
                }
            } else {
                binding.thumbnail.setImageResource(R.drawable.bg_video_placeholder)
            }

            binding.root.setOnClickListener { onPlay(entry) }
            binding.shareButton.setOnClickListener { onShare(entry) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<TimelineRow>() {
        override fun areItemsTheSame(oldItem: TimelineRow, newItem: TimelineRow): Boolean =
            oldItem::class == newItem::class && oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: TimelineRow, newItem: TimelineRow): Boolean =
            oldItem == newItem
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_VIDEO = 1
    }
}
