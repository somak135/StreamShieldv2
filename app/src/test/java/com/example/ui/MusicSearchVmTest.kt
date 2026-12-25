package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.MusicSearchHistory
import com.example.data.StreamShieldDatabase
import com.example.data.UserPreferencesRepository
import com.example.recommend.ChannelAvatars
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Music tab's search history in the ViewModel: music searches (from the app's search screen
 * or typed into YouTube Music's own page) go to the Music tab's list, YouTube's to Home's, links
 * to neither, and "Clear search history" empties both. An artist tap that searches for the name,
 * and Back to a search page, record nothing.
 * (Short names: the test opens the database, and Robolectric names its temp folder after the test.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicSearchVmTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val prefs get() = UserPreferencesRepository(app)
    private val dao get() = StreamShieldDatabase.getInstance(app).libraryDao()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        runBlocking {
            prefs.setSponsorSkipEnabled(false)
            // The database outlives a test (one instance per process): start without Home's searches.
            dao.clearSearches()
        }
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        runBlocking { prefs.setSponsorSkipEnabled(true) }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
    }

    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun homeSearches(): List<String> = runBlocking { dao.allSearches() }.map { it.query }.sorted()

    @Test
    fun `kept apart`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })

        // The Music tab's search screen: typed, then a suggestion, then the first one again.
        vm.searchMusic("dua lipa")
        settle({ vm.recentMusicSearches.value == listOf("dua lipa") })
        vm.searchMusic(" Levitating ")
        settle({ vm.recentMusicSearches.value.size == 2 })
        vm.searchMusic("Dua Lipa")
        settle({ vm.recentMusicSearches.value == listOf("Dua Lipa", "Levitating") })
        assertEquals(listOf("Dua Lipa", "Levitating"), vm.recentMusicSearches.value)

        // Typed into YouTube Music's own search box (its results page loads in the player page).
        vm.onPageChanged("https://music.youtube.com/search?q=abba%20gold", loading = true)
        settle({ vm.recentMusicSearches.value.firstOrNull() == "abba gold" })
        assertEquals(listOf("abba gold", "Dua Lipa", "Levitating"), vm.recentMusicSearches.value)

        // Home's search (and YouTube's results page) go to Home's history only.
        vm.search("cat videos")
        vm.onBrowsePageChanged("https://m.youtube.com/results?search_query=dog+videos", loading = true)
        settle({ homeSearches() == listOf("cat videos", "dog videos") })
        assertEquals(listOf("cat videos", "dog videos"), homeSearches())
        assertEquals(listOf("abba gold", "Dua Lipa", "Levitating"), vm.recentMusicSearches.value)

        // Links only open, here and in YouTube Music's own box.
        vm.searchMusic("https://music.youtube.com/watch?v=abcdefghijk")
        vm.onPageChanged("https://music.youtube.com/search?q=https%3A%2F%2Fyoutu.be%2Fabcdefghijk", loading = true)
        settle(maxMs = 300)
        assertEquals(listOf("abba gold", "Dua Lipa", "Levitating"), vm.recentMusicSearches.value)
        assertEquals(listOf("cat videos", "dog videos"), homeSearches())

        // Saved on the phone: a new start reads them.
        assertEquals(listOf("abba gold", "Dua Lipa", "Levitating"), MusicSearchHistory(app).apply { load() }.recent.value)
    }

    @Test
    fun `artist tap`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        vm.searchMusic("abba")
        settle({ vm.recentMusicSearches.value == listOf("abba") })

        // An artist without a known channel opens a search for the name: not a search the user made.
        vm.openMusicArtist("", "Queen - Topic")
        vm.onPageChanged("https://music.youtube.com/search?q=Queen", loading = true)
        vm.onPageChanged("https://music.youtube.com/search?q=queen", loading = false)
        settle(maxMs = 300)
        assertEquals(listOf("abba"), vm.recentMusicSearches.value)

        // Typed into YouTube Music's own box afterwards: recorded, the artist's name too.
        vm.onPageChanged("https://music.youtube.com/search?q=beatles", loading = false)
        settle({ vm.recentMusicSearches.value.size == 2 })
        vm.onPageChanged("https://music.youtube.com/search?q=Queen", loading = false)
        settle({ vm.recentMusicSearches.value.size == 3 })
        assertEquals(listOf("Queen", "beatles", "abba"), vm.recentMusicSearches.value)
    }

    @Test
    fun `back to a search`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        // Two searches typed into YouTube Music's own box, then Back to the first.
        vm.onPageChanged("https://music.youtube.com/search?q=queen", loading = false)
        settle({ vm.recentMusicSearches.value == listOf("queen") })
        vm.onPageChanged("https://music.youtube.com/search?q=abba", loading = false)
        settle({ vm.recentMusicSearches.value == listOf("abba", "queen") })
        vm.onPageChanged("https://music.youtube.com/search?q=queen", loading = false, revisit = true)
        settle(maxMs = 300)
        assertEquals(listOf("abba", "queen"), vm.recentMusicSearches.value)

        // The same words searched again (a new page): to the top.
        vm.onPageChanged("https://music.youtube.com/watch?v=abcdefghijk", loading = false)
        vm.onPageChanged("https://music.youtube.com/search?q=queen", loading = false)
        settle({ vm.recentMusicSearches.value.firstOrNull() == "queen" })
        assertEquals(listOf("queen", "abba"), vm.recentMusicSearches.value)
    }

    @Test
    fun `removed and cleared`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        vm.searchMusic("queen")
        settle({ vm.recentMusicSearches.value.size == 1 })
        vm.searchMusic("abba")
        vm.search("cat videos")
        settle({ vm.recentMusicSearches.value.size == 2 && homeSearches().isNotEmpty() })

        vm.deleteMusicSearch("QUEEN")
        settle({ vm.recentMusicSearches.value == listOf("abba") })
        assertEquals(listOf("abba"), vm.recentMusicSearches.value)
        assertEquals(listOf("cat videos"), homeSearches())

        vm.clearSearchHistory()
        settle({ vm.recentMusicSearches.value.isEmpty() && homeSearches().isEmpty() })
        assertTrue(vm.recentMusicSearches.value.isEmpty())
        assertTrue(homeSearches().isEmpty())
        assertTrue(MusicSearchHistory(app).apply { load() }.recent.value.isEmpty())
    }
}
