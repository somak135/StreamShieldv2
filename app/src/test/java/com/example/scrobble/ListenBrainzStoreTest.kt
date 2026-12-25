package com.example.scrobble

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The token is kept apart (out of backups) and what Settings says about it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListenBrainzStoreTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ListenBrainz.resetForTest()
    }

    @Test
    fun `a checked token is saved with its account, signed out on a 401, removed on request`() {
        val store = ListenBrainzStore(context)
        assertEquals(ListenBrainzStore.Account(), store.account.value)
        store.markSignedOut()   // nothing saved: nothing to sign out
        assertFalse(store.account.value.signedOut)
        store.save(" 0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0 ", "tester")
        assertEquals("0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0", store.token)
        assertEquals(ListenBrainzStore.Account(true, "tester", false), store.account.value)
        store.markSignedOut()
        assertTrue(store.account.value.signedOut)
        // Read again (another process): the same.
        assertEquals(ListenBrainzStore.Account(true, "tester", true), ListenBrainzStore(context).account.value)
        // Checking the token again clears it.
        store.save(store.token, "tester")
        assertFalse(store.account.value.signedOut)
        store.remove()
        assertEquals("", store.token)
        assertEquals(ListenBrainzStore.Account(), store.account.value)
        // Its own file, which the backup rules leave out.
        assertEquals("listenbrainz", ListenBrainzStore.FILE)
    }

    @Test
    fun `the token and the widget's song are left out of backups and transfers`() {
        val xml = File("src/main/res/xml")
        val backup = File(xml, "backup_rules.xml").readText()
        val extraction = File(xml, "data_extraction_rules.xml").readText()
        for (file in listOf("listenbrainz.xml", "music_widget.xml")) {
            val rule = "<exclude domain=\"sharedpref\" path=\"$file\" />"
            assertTrue(file, backup.contains(rule))
            val cloud = extraction.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
            val transfer = extraction.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
            assertTrue(file, cloud.contains(rule))
            assertTrue(file, transfer.contains(rule))
        }
        // The waiting listens are in noBackupFilesDir, which Android never backs up.
        assertTrue(ListenBrainz.get(context).queue.count() == 0)
        assertEquals("listenbrainz_queue.jsonl", ListenBrainz.QUEUE_FILE)
    }

    @Test
    fun `Settings says who is signed in, what failed and what waits`() {
        assertEquals("", ListenBrainzUi().statusLine)
        assertEquals("", ListenBrainzUi().waitingLine)
        val signedIn = ListenBrainzUi(ListenBrainzStore.Account(true, "tester", false), waiting = 1)
        assertEquals("Signed in as tester", signedIn.statusLine)
        assertEquals("1 listen waiting to send", signedIn.waitingLine)
        assertEquals("12 listens waiting to send", signedIn.copy(waiting = 12).waitingLine)
        assertEquals(ListenBrainzUi.SIGNED_OUT, signedIn.copy(account = signedIn.account.copy(signedOut = true)).statusLine)
        assertTrue(ListenBrainzUi.SIGNED_OUT.startsWith("ListenBrainz signed you out"))
        assertEquals("Checking…", signedIn.copy(status = ListenBrainzUi.CHECKING).statusLine)
        assertEquals("ListenBrainz doesn't know this token", ListenBrainzUi(status = ListenBrainzUi.UNKNOWN_TOKEN).statusLine)
    }

    @Test
    fun `the switches are off by default and in backups, the token is not`() = kotlinx.coroutines.runBlocking {
        val repo = com.example.data.UserPreferencesRepository(context)
        val defaults = repo.preferencesFlow.first()
        assertFalse(defaults.listenBrainzEnabled)
        assertFalse(defaults.listenBrainzNowPlaying)
        ListenBrainzStore(context).save("0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0", "tester")
        repo.setListenBrainzEnabled(true)
        repo.setListenBrainzNowPlaying(true)
        val on = repo.preferencesFlow.first()
        assertTrue(on.listenBrainzEnabled && on.listenBrainzNowPlaying)
        val json = repo.toBackupJson(on)
        assertTrue(json.getBoolean("listenBrainzEnabled"))
        assertTrue(json.getBoolean("listenBrainzNowPlaying"))
        assertFalse(json.toString().contains("0f1e2d3c") || json.toString().contains("tester"))
        repo.setListenBrainzEnabled(false)
        repo.setListenBrainzNowPlaying(false)
        repo.restoreFromBackup(json)
        assertTrue(repo.preferencesFlow.first().listenBrainzEnabled)
        assertTrue(repo.preferencesFlow.first().listenBrainzNowPlaying)
        // The settings outlive this test's app (one DataStore per test run): off again.
        repo.setListenBrainzEnabled(false)
        repo.setListenBrainzNowPlaying(false)
    }

    @Test
    fun `nothing is kept without a token`() {
        val lb = ListenBrainz.get(context)
        val listen = Listen(1_766_664_000L, "Artist", "Song", 200)
        lb.listened(listen)
        assertEquals(0, lb.queue.count())
        lb.store.save("token", "tester")
        lb.listened(listen)
        assertEquals(listOf(listen), lb.queue.peek(5))
        // Signed out: still kept, sent once a token is checked again.
        lb.store.markSignedOut()
        lb.listened(listen.copy(listenedAt = 1_766_664_500L))
        assertEquals(2, lb.queue.count())
        lb.queue.clear()
    }
}
