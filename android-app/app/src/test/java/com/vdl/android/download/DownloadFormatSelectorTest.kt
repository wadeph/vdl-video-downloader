package com.vdl.android.download

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadFormatSelectorTest {

    @Test
    fun xPrefersMuxedMp4OverHlsFragments() {
        assertEquals("b[ext=mp4]/b/bv*+ba", formatSelector("X"))
    }

    @Test
    fun otherPlatformsKeepBestQualitySelection() {
        assertEquals("bv*+ba/b", formatSelector("YouTube"))
        assertEquals("bv*+ba/b", formatSelector("Instagram"))
    }
}
