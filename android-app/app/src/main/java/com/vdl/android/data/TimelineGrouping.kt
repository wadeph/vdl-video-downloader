package com.vdl.android.data

import java.time.Instant
import java.time.ZoneId

/** 时间轴按下载日期分组的纯逻辑，便于单元测试。 */
internal object TimelineGrouping {

    data class Day(
        val epochDay: Long,
        val entries: List<LibraryEntry>,
    )

    /** 只保留本机可读取的视频，按日期倒序分组，组内按时间倒序。 */
    fun group(
        entries: List<LibraryEntry>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Day> = entries
        .filter { it.local?.hasSource == true }
        .groupBy { epochDay(it.timestamp, zone) }
        .toSortedMap(reverseOrder())
        .map { (day, list) -> Day(day, list.sortedByDescending { it.timestamp }) }

    private fun epochDay(timestamp: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(timestamp.coerceAtLeast(0L)).atZone(zone).toLocalDate().toEpochDay()
}
