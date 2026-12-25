package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.AdBlockShieldEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Blocked channels, word filters and "Skip Shorts made with AI": stored, backed up, sent to the pages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FilterPreferencesTest {

    private val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
    private val a = BlockedChannel("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel A", at = 1L)
    private val b = BlockedChannel("", "Channel B", at = 2L)

    // The preferences store can outlive a test in the same process: each test starts empty.
    @Before
    fun clear() = runBlocking {
        val p = repo.preferencesFlow.first()
        p.blockedChannels.forEach { repo.unblockChannel(it.key) }
        p.wordFilters.forEach { repo.removeWordFilter(it) }
        repo.setSkipAiShorts(false)
    }

    @Test
    fun `nothing is blocked or filtered by default and the AI switch is off`() = runBlocking {
        val defaults = ShieldPreferencesState()
        assertTrue(defaults.blockedChannels.isEmpty())
        assertTrue(defaults.wordFilters.isEmpty())
        assertFalse(defaults.skipAiShorts)
        val p = repo.preferencesFlow.first()
        assertTrue(p.blockedChannels.isEmpty())
        assertTrue(p.wordFilters.isEmpty())
        assertFalse(p.skipAiShorts)
    }

    @Test
    fun `blocking, unblocking and word filters are stored`() = runBlocking {
        assertTrue(repo.blockChannel(a))
        assertTrue(repo.blockChannel(b))
        // Blocked again: one entry, the name brought up to date.
        assertTrue(repo.blockChannel(a.copy(name = "Channel A renamed", at = 9L)))
        var p = repo.preferencesFlow.first()
        assertEquals(listOf("Channel A renamed", "Channel B"), p.blockedChannels.map { it.name })
        assertEquals(1L, p.blockedChannels.first().at)
        repo.unblockChannel(a.key)
        assertEquals(listOf(b), repo.preferencesFlow.first().blockedChannels)

        assertTrue(repo.addWordFilter("  Spoiler   alert "))
        assertFalse(repo.addWordFilter("SPOILER ALERT"))
        assertFalse(repo.addWordFilter("   "))
        assertTrue(repo.addWordFilter("minecraft"))
        p = repo.preferencesFlow.first()
        assertEquals(listOf("Spoiler alert", "minecraft"), p.wordFilters)
        repo.removeWordFilter("spoiler ALERT")
        assertEquals(listOf("minecraft"), repo.preferencesFlow.first().wordFilters)

        repo.setSkipAiShorts(true)
        assertTrue(repo.preferencesFlow.first().skipAiShorts)
    }

    @Test
    fun `a backup carries them, and a restore adds to what is blocked here`() = runBlocking {
        repo.blockChannel(a)
        repo.addWordFilter("minecraft")
        repo.setSkipAiShorts(true)
        val backup = repo.toBackupJson(repo.preferencesFlow.first())
        assertEquals("UCaaaaaaaaaaaaaaaaaaaaaa", backup.getJSONArray("blockedChannels").getJSONObject(0).getString("id"))
        assertEquals("minecraft", backup.getJSONArray("wordFilters").getString(0))
        assertTrue(backup.getBoolean("skipAiShorts"))

        // Since the backup: A unblocked, B blocked, the word swapped for another, the switch off.
        repo.unblockChannel(a.key)
        repo.blockChannel(b)
        repo.removeWordFilter("minecraft")
        repo.addWordFilter("cats")
        repo.setSkipAiShorts(false)
        repo.restoreFromBackup(JSONObject(backup.toString()))
        val p = repo.preferencesFlow.first()
        assertEquals(setOf(a.key, b.key), p.blockedChannels.map { it.key }.toSet())
        assertEquals(listOf("cats", "minecraft"), p.wordFilters)
        assertTrue(p.skipAiShorts)

        // A backup from before these settings leaves them as they are.
        repo.restoreFromBackup(JSONObject().put("autoplayEnabled", true))
        assertEquals(p.blockedChannels, repo.preferencesFlow.first().blockedChannels)
        assertEquals(p.wordFilters, repo.preferencesFlow.first().wordFilters)
    }

    @Test
    fun `both pages get the lists and only the Shorts tab gets the AI switch`() {
        val prefs = ShieldPreferencesState(
            blockedChannels = listOf(a, b, BlockedChannel("", "Handle", handle = "@handle")),
            wordFilters = listOf("minecraft", "spoiler alert"),
            skipAiShorts = true
        )
        for (role in listOf("player", "browse", "shorts")) {
            val filters = JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = role)).getJSONObject("filters")
            val channels = filters.getJSONArray("channels")
            assertEquals(3, channels.length())
            assertEquals("UCaaaaaaaaaaaaaaaaaaaaaa", channels.getJSONObject(0).getString("i"))
            assertFalse(channels.getJSONObject(1).has("i"))
            assertEquals("Channel B", channels.getJSONObject(1).getString("n"))
            assertEquals("@handle", channels.getJSONObject(2).getString("h"))
            assertEquals(JSONArray(listOf("minecraft", "spoiler alert")).toString(), filters.getJSONArray("words").toString())
            assertEquals(role, role == "shorts", filters.getBoolean("ai"))
        }
        val empty = JSONObject(AdBlockShieldEngine.configJson(ShieldPreferencesState(), inPip = false)).getJSONObject("filters")
        assertEquals(0, empty.getJSONArray("channels").length())
        assertEquals(0, empty.getJSONArray("words").length())
    }

    @Test
    fun `the block counters alone do not make the pages' config again`() = runBlocking {
        assertTrue(repo.blockChannel(a))
        repo.addWordFilter("minecraft")
        val before = repo.preferencesFlow.first()
        repo.addBlockedCounts(3, 7)
        val counted = repo.preferencesFlow.first()
        assertTrue(counted.requestsBlockedCount > before.requestsBlockedCount)
        // The lists are the same instances while unchanged (compared by identity first).
        assertTrue(counted.blockedChannels === before.blockedChannels)
        assertTrue(counted.wordFilters === before.wordFilters)
        assertTrue(counted.sameExceptCounts(before))
        repo.addWordFilter("spoiler")
        assertFalse(repo.preferencesFlow.first().sameExceptCounts(counted))
        assertFalse(before.sameExceptCounts(before.copy(skipAiShorts = true)))
        assertFalse(before.sameExceptCounts(before.copy(hideShorts = !before.hideShorts)))
    }
}
