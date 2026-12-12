package com.vdl.android.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FavoritesStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun storeFile() = File(temporaryFolder.root, "favorites.json")

    @Test
    fun favoritesSurviveANewStoreInstance() {
        FavoritesStore(storeFile()).setFavorite("content://media/1", true)

        assertTrue("content://media/1" in FavoritesStore(storeFile()).readAll())
    }

    @Test
    fun removingAFavoritePersists() {
        val store = FavoritesStore(storeFile())
        store.setFavorite("content://media/1", true)
        store.remove("content://media/1")

        assertFalse("content://media/1" in FavoritesStore(storeFile()).readAll())
    }

    @Test
    fun togglingOnlyAffectsTheRequestedKey() {
        val store = FavoritesStore(storeFile())
        store.setFavorite("a.mp4", true)
        store.setFavorite("b.mp4", true)
        store.setFavorite("a.mp4", false)

        assertEquals(setOf("b.mp4"), store.readAll())
    }

    @Test
    fun corruptFileIsIgnored() {
        storeFile().writeText("{ broken favorites")

        assertTrue(FavoritesStore(storeFile()).readAll().isEmpty())
    }

    @Test
    fun blankKeysAreIgnored() {
        val store = FavoritesStore(storeFile())
        store.setFavorite("   ", true)

        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun saveLeavesNoTemporaryFilesBehind() {
        val store = FavoritesStore(storeFile())
        store.setFavorite("a.mp4", true)
        store.setFavorite("b.mp4", true)

        val leftovers = temporaryFolder.root.listFiles()
            ?.filter { it.name.endsWith(".tmp") }
            .orEmpty()
        assertTrue(leftovers.isEmpty())
        assertEquals(2, store.readAll().size)
    }
}
