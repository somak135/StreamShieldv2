package com.example.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Music tab's own recent searches (MusicSearchHistory): order, duplicates, the cap, removal and clearing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicSearchHistoryTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `newest first and one per query whatever its case`() {
        var list = emptyList<String>()
        list = MusicSearchHistory.added(list, "dua lipa")
        list = MusicSearchHistory.added(list, "  abba ")
        list = MusicSearchHistory.added(list, "Dua Lipa")
        // The latest wording is kept, at the top.
        assertEquals(listOf("Dua Lipa", "abba"), list)
        // Blank searches are not kept.
        assertEquals(list, MusicSearchHistory.added(list, "   "))
    }

    @Test
    fun `thirty kept and long ones cut`() {
        var list = emptyList<String>()
        for (i in 1..40) list = MusicSearchHistory.added(list, "song $i")
        assertEquals(MusicSearchHistory.KEEP, list.size)
        assertEquals("song 40", list.first())
        assertEquals("song 11", list.last())
        val long = "x".repeat(200)
        assertEquals(MusicSearchHistory.MAX_LENGTH, MusicSearchHistory.added(emptyList(), long).single().length)
    }

    @Test
    fun `removed in any case and odd saved values read safely`() {
        assertEquals(listOf("abba"), MusicSearchHistory.removed(listOf("Dua Lipa", "abba"), "dua lipa"))
        assertEquals(emptyList<String>(), MusicSearchHistory.decode("not json"))
        assertEquals(emptyList<String>(), MusicSearchHistory.decode(null))
        // Numbers and blanks are dropped; a duplicate keeps its newest (first) place.
        assertEquals(listOf("b", "a"), MusicSearchHistory.decode("""["b", 3, "", "a", "B"]"""))
        val list = listOf("one", "two \"quoted\"", "три")
        assertEquals(list, MusicSearchHistory.decode(MusicSearchHistory.encode(list)))
    }

    @Test
    fun `store records, removes, clears and keeps them`() {
        val store = MusicSearchHistory(app)
        store.load()
        assertTrue(store.recent.value.isEmpty())
        assertTrue(store.record("abba"))
        assertTrue(store.record("dua lipa"))
        // The same search again at the top changes nothing (the page reports it after the app did).
        assertFalse(store.record("Dua lipa".lowercase()))
        assertEquals(listOf("dua lipa", "abba"), store.recent.value)

        // Read again by a new store (the app started again).
        val again = MusicSearchHistory(app)
        assertTrue(again.recent.value.isEmpty()) // not read until asked
        again.load()
        assertEquals(listOf("dua lipa", "abba"), again.recent.value)

        assertTrue(again.remove("ABBA"))
        assertFalse(again.remove("not there"))
        assertEquals(listOf("dua lipa"), again.recent.value)
        assertEquals(listOf("dua lipa"), MusicSearchHistory(app).apply { load() }.recent.value)

        again.clear()
        assertTrue(again.recent.value.isEmpty())
        assertTrue(MusicSearchHistory(app).apply { load() }.recent.value.isEmpty())
    }

    @Test
    fun `a search before the list was read keeps the saved ones`() {
        MusicSearchHistory(app).record("abba")
        val store = MusicSearchHistory(app)
        store.record("queen")
        assertEquals(listOf("queen", "abba"), store.recent.value)
        // Its own file, apart from everything else the app keeps.
        val saved = app.getSharedPreferences(MusicSearchHistory.FILE, Context.MODE_PRIVATE).getString("recent", null)
        assertEquals("""["queen","abba"]""", saved)
    }
}
