package com.vdl.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLibraryTest {

    @Test
    fun keepsDisplayNameWhenNotTaken() {
        assertEquals("clip.mp4", MediaLibrary.uniqueName("clip.mp4", emptySet()))
    }

    @Test
    fun appendsSuffixWhenNameTaken() {
        assertEquals(
            "clip (2).mp4",
            MediaLibrary.uniqueName("clip.mp4", setOf("clip.mp4")),
        )
        assertEquals(
            "clip (3).mp4",
            MediaLibrary.uniqueName("clip.mp4", setOf("clip.mp4", "clip (2).mp4")),
        )
    }

    @Test
    fun recognizesOnlyVideoExtensions() {
        assertTrue(MediaLibrary.isMediaFileName("clip.MP4"))
        assertTrue(MediaLibrary.isMediaFileName("clip.webm"))
        assertFalse(MediaLibrary.isMediaFileName("clip.part"))
        assertFalse(MediaLibrary.isMediaFileName("clip.jpg"))
    }

    @Test
    fun mediaEntryProducesContentUriItem() {
        val entry = MediaEntry(
            uri = "content://media/external/video/media/42",
            displayName = "Sunset drive [aqz-KE-bpKQ].mp4",
            sizeBytes = 2048L,
            dateMillis = 1_700_000_000_000L,
        )
        val item = VideoItem.fromMedia(entry)
        assertNull(item.file)
        assertEquals(entry.uri, item.uri)
        assertEquals(entry.uri, item.storageKey)
        assertEquals("Sunset drive", item.title)
        assertEquals(2048L, item.sizeBytes)
        assertTrue(item.hasSource)
    }
}
