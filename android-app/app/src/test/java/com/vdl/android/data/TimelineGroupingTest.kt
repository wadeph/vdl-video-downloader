package com.vdl.android.data

import com.vdl.android.cloud.CloudSyncStatus
import com.vdl.android.cloud.CloudVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TimelineGroupingTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun local(name: String, date: LocalDate, hour: Int): LibraryEntry = LibraryEntry(
        local = VideoItem(
            file = null,
            title = name,
            timestamp = at(date, hour),
            sizeBytes = 1024L,
            uri = "content://media/external/video/media/$name",
            displayName = "$name.mp4",
        ),
        cloud = null,
        syncStatus = CloudSyncStatus.LOCAL_ONLY,
    )

    private fun at(date: LocalDate, hour: Int): Long =
        date.atTime(LocalTime.of(hour, 0)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun groupsByDayNewestFirst() {
        val day1 = LocalDate.of(2026, 11, 8)
        val day2 = LocalDate.of(2026, 11, 7)
        val days = TimelineGrouping.group(
            listOf(
                local("morning", day2, 9),
                local("evening", day1, 20),
                local("noon", day1, 12),
            ),
            zone,
        )

        assertEquals(2, days.size)
        assertEquals(day1.toEpochDay(), days[0].epochDay)
        assertEquals(listOf("evening", "noon"), days[0].entries.map { it.title })
        assertEquals(day2.toEpochDay(), days[1].epochDay)
        assertEquals(listOf("morning"), days[1].entries.map { it.title })
    }

    @Test
    fun excludesCloudOnlyAndMissingSources() {
        val day = LocalDate.of(2026, 11, 8)
        val cloudOnly = LibraryEntry(
            local = null,
            cloud = CloudVideo(
                id = "cloud-1",
                status = "available",
                fileName = "remote.mp4",
                title = "Remote",
                creator = "",
                platform = "YouTube",
                durationSeconds = 10,
                webpageUrl = "https://youtu.be/x",
                sourceId = "x",
                sizeBytes = 2048,
                contentType = "video/mp4",
                downloadedAt = at(day, 8),
            ),
            syncStatus = CloudSyncStatus.SYNCED,
        )
        val missingSource = LibraryEntry(
            local = VideoItem(
                file = null,
                title = "gone",
                timestamp = at(day, 9),
                sizeBytes = 0,
                uri = null,
            ),
            cloud = null,
            syncStatus = CloudSyncStatus.LOCAL_ONLY,
        )

        val days = TimelineGrouping.group(
            listOf(cloudOnly, missingSource, local("kept", day, 10)),
            zone,
        )

        assertEquals(1, days.size)
        assertEquals(listOf("kept"), days[0].entries.map { it.title })
    }

    @Test
    fun emptyInputProducesNoDays() {
        assertTrue(TimelineGrouping.group(emptyList(), zone).isEmpty())
    }
}
