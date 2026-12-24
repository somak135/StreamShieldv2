package com.example.recommend

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.dislikesLine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The measure of the softer dislikes in Settings: how many channels (artists) the last list
 * lowered for a dislike and how many it left out (2 or more), kept with the list across a
 * restart and shown as counts only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DislikeCountsTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `counts survive the saved file and damaged ones are dropped`() {
        val counts = DislikeCounts(lowered = 3, leftOut = 1)
        assertEquals(counts, DislikeCounts.fromJson(counts.toJson()))
        assertNull(DislikeCounts.fromJson(null))
        assertNull(DislikeCounts.fromJson(JSONArray().put(2)))
        assertNull(DislikeCounts.fromJson(JSONArray().put("x").put(1)))
        assertNull(DislikeCounts.fromJson(JSONArray().put(-1).put(0)))
        // More left out than lowered cannot happen: left out are lowered too.
        assertNull(DislikeCounts.fromJson(JSONArray().put(1).put(2)))
    }

    @Test
    fun `Home keeps the last list's counts across a restart`() = runBlocking {
        val file = File(context.filesDir, "for_you.json")
        file.writeText(JSONObject().put("v", 2).put("at", 1L).put("dislikes", JSONArray().put(4).put(2)).toString())
        val repo = ForYouRepository(context)
        repo.load()
        assertEquals(DislikeCounts(4, 2), repo.dislikes)
        // Written again with the list (e.g. when the app goes to the background).
        repo.persist()
        assertEquals(DislikeCounts(4, 2), DislikeCounts.fromJson(JSONObject(file.readText()).optJSONArray("dislikes")))
    }

    @Test
    fun `Quick picks keep the last list's counts across a restart`() = runBlocking {
        val file = File(context.filesDir, "music_for_you.json")
        file.writeText(JSONObject().put("v", 1).put("at", 1L).put("dislikes", JSONArray().put(1).put(0)).toString())
        val repo = MusicForYouRepository(context)
        repo.load()
        assertEquals(DislikeCounts(1, 0), repo.dislikes)
        repo.persist()
        assertEquals(DislikeCounts(1, 0), DislikeCounts.fromJson(JSONObject(file.readText()).optJSONArray("dislikes")))
    }

    @Test
    fun `a list saved before the counts has none, and none are written`() = runBlocking {
        val file = File(context.filesDir, "for_you.json")
        file.writeText(JSONObject().put("v", 2).put("at", 1L).toString())
        val repo = ForYouRepository(context)
        repo.load()
        assertNull(repo.dislikes)
        repo.persist()
        assertFalse(JSONObject(file.readText()).has("dislikes"))
    }

    @Test
    fun `Settings shows the counts in plain words, and nothing before a list counted them`() {
        assertNull(dislikesLine(null, music = false))
        assertEquals(
            "Dislikes at the last update: 3 channels lowered, 1 left out (2 or more dislikes, a Short counts half).",
            dislikesLine(DislikeCounts(3, 1), music = false)
        )
        assertEquals(
            "Dislikes at the last update: 1 artist lowered, 0 left out (2 or more dislikes).",
            dislikesLine(DislikeCounts(1, 0), music = true)
        )
        assertEquals(
            "Dislikes at the last update: 0 artists lowered, 0 left out (2 or more dislikes).",
            dislikesLine(DislikeCounts(0, 0), music = true)
        )
    }
}
