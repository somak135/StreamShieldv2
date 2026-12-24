package com.example.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import com.example.engine.AdBlockShieldEngine
import com.example.ui.screens.DiagnosticItem
import com.example.ui.screens.diagnosticItems
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Hide Shorts", "Original audio and titles" and the bot-check report (December 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageOptionsTest {

    @Test
    fun `both settings are on unless turned off and reach both pages`() {
        val on = ShieldPreferencesState()
        assertTrue(on.hideShorts)
        assertTrue(on.originalAudio)
        for (role in listOf("player", "browse")) {
            val json = JSONObject(AdBlockShieldEngine.configJson(on, inPip = false, role = role))
            assertTrue(role, json.getBoolean("hideShorts"))
            assertTrue(role, json.getBoolean("originalAudio"))
        }
        val off = JSONObject(AdBlockShieldEngine.configJson(on.copy(hideShorts = false, originalAudio = false), inPip = false))
        assertFalse(off.getBoolean("hideShorts"))
        assertFalse(off.getBoolean("originalAudio"))
    }

    @Test
    fun `both settings are stored and survive a backup`() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        val first = repo.preferencesFlow.first()
        assertTrue(first.hideShorts)
        assertTrue(first.originalAudio)
        repo.setHideShorts(false)
        repo.setOriginalAudio(false)
        val backup = repo.toBackupJson(repo.preferencesFlow.first())
        assertFalse(backup.getBoolean("hideShorts"))
        assertFalse(backup.getBoolean("originalAudio"))
        repo.setHideShorts(true)
        repo.setOriginalAudio(true)
        repo.restoreFromBackup(backup)
        assertFalse(repo.preferencesFlow.first().hideShorts)
        assertFalse(repo.preferencesFlow.first().originalAudio)
        // A backup from before these settings leaves them as they are.
        repo.setHideShorts(true)
        repo.setOriginalAudio(true)
        repo.restoreFromBackup(JSONObject().put("autoplayEnabled", true))
        assertTrue(repo.preferencesFlow.first().hideShorts)
        assertTrue(repo.preferencesFlow.first().originalAudio)
    }

    @Test
    fun `the page's bot check report is read`() {
        val notice = BotCheck.parse(
            """{"videoId":"_1nIX3q6nHo","how":"response","reason":"Sign in to confirm you’re not a bot","url":"https://m.youtube.com/watch?v=_1nIX3q6nHo&t=12"}"""
        )
        assertNotNull(notice)
        assertEquals("_1nIX3q6nHo", notice!!.videoId)
        assertEquals("response", notice.how)
        assertEquals("https://m.youtube.com/watch?v=_1nIX3q6nHo&t=12", notice.url)
        // YouTube Music's page is loaded again as it was.
        assertEquals(
            "https://music.youtube.com/watch?v=abcdefghijk&list=RDAMVMabcdefghijk",
            BotCheck.parse("""{"videoId":"abcdefghijk","how":"page","url":"https://music.youtube.com/watch?v=abcdefghijk&list=RDAMVMabcdefghijk"}""")?.url
        )
        // Another address is never loaded: the video's own page instead; an unknown kind is "page".
        val odd = BotCheck.parse("""{"videoId":"abcdefghijk","how":"x","url":"https://example.com/watch?v=abcdefghijk"}""")
        assertEquals("https://m.youtube.com/watch?v=abcdefghijk", odd?.url)
        assertEquals("page", odd?.how)
        assertNull(BotCheck.parse("""{"videoId":"bad id!","url":"https://m.youtube.com/watch?v=x"}"""))
        assertNull(BotCheck.parse("not json"))
        assertNull(BotCheck.parse(null))
    }

    @Test
    fun `the bot check's message shows only over the video it is about`() {
        val video = BotCheckNotice("_1nIX3q6nHo", "response", "", "https://m.youtube.com/watch?v=_1nIX3q6nHo")
        assertEquals(video, BotCheck.shownOn(video, "https://m.youtube.com/watch?v=_1nIX3q6nHo&t=12"))
        // YouTube Music opened from the Music tab, or another video loaded since.
        assertNull(BotCheck.shownOn(video, "https://music.youtube.com/"))
        assertNull(BotCheck.shownOn(video, "https://m.youtube.com/watch?v=abcdefghijk"))
        assertNull(BotCheck.shownOn(video, ""))
        assertNull(BotCheck.shownOn(null, "https://m.youtube.com/watch?v=_1nIX3q6nHo"))
        val song = BotCheckNotice("abcdefghijk", "page", "", "https://music.youtube.com/watch?v=abcdefghijk")
        assertEquals(song, BotCheck.shownOn(song, "https://music.youtube.com/watch?v=abcdefghijk&list=RDAMVMabcdefghijk"))
    }

    @Test
    fun `bot checks get one line in diagnostics`() {
        val none = diagnosticItems(lastStart = null)
        assertTrue(none.none { it is DiagnosticItem.Value && it.label == "YouTube bot checks" })
        val some = diagnosticItems(lastStart = null, botChecks = BotCheckStats(count = 2, lastAt = 1_798_000_000_000L))
        val line = some.filterIsInstance<DiagnosticItem.Value>().single { it.label == "YouTube bot checks" }
        assertTrue(line.value, line.value.startsWith("2, last at "))
    }
}
