package com.vdl.android.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class DateFilter {
    ALL,
    TODAY,
    LAST_7_DAYS,
    LAST_30_DAYS,
    SPECIFIC,
}

/** 纯函数式的视频筛选（日期、平台、关键词），便于单元测试。 */
object VideoFilter {

    fun filter(
        videos: List<VideoItem>,
        filter: DateFilter,
        specificDate: LocalDate? = null,
        query: String = "",
        platform: String? = null,
        now: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<VideoItem> {
        val keyword = query.trim()
        return videos.filter { video ->
            matchesQuery(video, keyword) &&
                matchesPlatform(video, platform) &&
                matchesDate(video, filter, specificDate, now, zone)
        }
    }

    /** 云端与本机合并后的视频库使用同一套筛选规则。 */
    fun filterEntries(
        videos: List<LibraryEntry>,
        filter: DateFilter,
        specificDate: LocalDate? = null,
        query: String = "",
        platform: String? = null,
        favoritesOnly: Boolean = false,
        favoriteKeys: Set<String> = emptySet(),
        now: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<LibraryEntry> {
        val keyword = query.trim()
        return videos.filter { video ->
            matchesQuery(video.title, video.creator, keyword) &&
                matchesPlatform(video.platform, platform) &&
                matchesDate(video.timestamp, filter, specificDate, now, zone) &&
                (!favoritesOnly || video.key in favoriteKeys)
        }
    }

    private fun matchesQuery(title: String, creator: String, keyword: String): Boolean {
        if (keyword.isBlank()) return true
        val normalized = keyword.lowercase(Locale.ROOT)
        return title.lowercase(Locale.ROOT).contains(normalized) ||
            creator.lowercase(Locale.ROOT).contains(normalized)
    }

    private fun matchesQuery(video: VideoItem, keyword: String): Boolean =
        matchesQuery(video.title, video.creator, keyword)

    private fun matchesPlatform(video: VideoItem, platform: String?): Boolean =
        matchesPlatform(video.platform, platform)

    private fun matchesPlatform(platformValue: String, platform: String?): Boolean {
        if (platform.isNullOrBlank()) return true
        return platformValue.equals(platform, ignoreCase = true)
    }

    private fun matchesDate(
        video: VideoItem,
        filter: DateFilter,
        specificDate: LocalDate?,
        now: LocalDate,
        zone: ZoneId,
    ): Boolean = matchesDate(video.timestamp, filter, specificDate, now, zone)

    private fun matchesDate(
        timestamp: Long,
        filter: DateFilter,
        specificDate: LocalDate?,
        now: LocalDate,
        zone: ZoneId,
    ): Boolean {
        if (filter == DateFilter.ALL) return true
        val date = localDate(timestamp, zone)
        return when (filter) {
            DateFilter.ALL -> true
            DateFilter.TODAY -> date == now
            DateFilter.LAST_7_DAYS ->
                !date.isBefore(now.minusDays(6)) && !date.isAfter(now)
            DateFilter.LAST_30_DAYS ->
                !date.isBefore(now.minusDays(29)) && !date.isAfter(now)
            DateFilter.SPECIFIC -> specificDate != null && date == specificDate
        }
    }

    fun localDate(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
}
