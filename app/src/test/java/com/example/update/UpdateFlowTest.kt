package com.example.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.appUpdateStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * The in-app update in steps (28 Dec 2026, no install permission): Android's DownloadManager
 * downloads it, the app checks it, and the card's Open Files (Install on Android 7) opens where Android's
 * installer is reached on this Android version; "Download in browser instead" whenever the app
 * cannot finish.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateFlowTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val opened = mutableListOf<String>()
    private val screens = mutableListOf<Intent>()
    private val dir = kotlin.io.path.createTempDirectory("dl").toFile()
    private lateinit var github: FakeGitHub
    private lateinit var downloads: FakeDownloads

    @Before
    fun clean() {
        context.getSharedPreferences("app_update", Context.MODE_PRIVATE).edit().clear().commit()
        github = FakeGitHub().apply {
            routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(42).toByteArray()
            routes[UpdateRule.STABLE_APK_URL] = 200 to apkBytes
        }
        downloads = FakeDownloads(github.client, dir)
    }

    @After
    fun stop() {
        scope.coroutineContext[Job]?.cancel()
    }

    private fun updater(
        sdk: Int = 35,
        accepts: (Intent) -> Boolean = { true },
        apkCheck: (java.io.File) -> Boolean = { true },
        installedCode: Int = 40,
        slowPollMs: Long = 200
    ) = AppUpdater(
        context, scope, github.client, installedCode = installedCode, installedName = "dev", official = true,
        apkIsOfficial = apkCheck, openUrl = { opened += it; true }, downloads = downloads, sdk = sdk,
        openScreen = { screens += it; accepts(it) }, pollMs = 50, slowPollMs = slowPollMs,
        pendingHeldMs = 300, clock = { System.currentTimeMillis() }
    )

    private fun offered(sdk: Int = 35, accepts: (Intent) -> Boolean = { true }, apkCheck: (java.io.File) -> Boolean = { true }): AppUpdater {
        val updater = updater(sdk, accepts, apkCheck)
        updater.check()
        waitUntil { !updater.state.value.checking }
        assertTrue(updater.state.value.available)
        return updater
    }

    private fun AppUpdater.updateAndWait() {
        update()
        waitUntil { !state.value.busy }
    }

    @Test
    fun `Update hands the APK to Android's download manager, and Open Files opens Files at Download`() {
        val updater = offered(sdk = 35)
        updater.update()
        assertTrue(updater.state.value.busy)
        waitUntil { !updater.state.value.busy }
        val (_, entry) = downloads.only()
        assertEquals(UpdateRule.STABLE_APK_URL, entry.url)
        assertEquals(42, entry.code)
        updater.state.value.let { s ->
            assertTrue(s.ready)
            assertEquals("Open Files", s.actionLabel)
            assertEquals("Downloaded. Tap Open Files, then FTATube-42.apk in Download, then Update.", appUpdateStatus(s))
            assertTrue(s.offerBrowser)
        }
        // Nothing opened by itself: the person taps Open Files.
        assertTrue(screens.isEmpty())
        updater.update()
        waitUntil { screens.isNotEmpty() }
        // Never Android's Downloads screen: it passes the app as the asker, and Android refuses.
        assertEquals(Intent.ACTION_VIEW, screens.single().action)
        assertEquals(DocumentsContract.Document.MIME_TYPE_DIR, screens.single().type)
        // The download is used, not fetched again.
        assertEquals(1, downloads.started.size)
        assertEquals(UpdateProblem.NONE, updater.state.value.problem)
    }

    @Test
    fun `on Android 10 and later Open Files opens the Download folder by storage path`() {
        val updater = offered(sdk = 33)
        updater.updateAndWait()
        assertEquals("Open Files", updater.state.value.actionLabel)
        updater.update()
        waitUntil { screens.isNotEmpty() }
        val folder = screens.first()
        assertEquals(Intent.ACTION_VIEW, folder.action)
        assertEquals(DocumentsContract.Document.MIME_TYPE_DIR, folder.type)
        assertEquals(
            DocumentsContract.buildDocumentUri(UpdateInstallRule.STORAGE_AUTHORITY, "primary:Download"),
            folder.data
        )
        assertEquals(1, screens.size)
        // Before Android 11 Files hides internal storage unless asked (review of 18b0c68, U1).
        assertTrue(folder.getBooleanExtra(UpdateInstallRule.EXTRA_SHOW_ADVANCED, false))
    }

    @Test
    fun `on Android 8 and 9 Files opens the app's own Download folder`() {
        val updater = offered(sdk = 28)
        updater.updateAndWait()
        assertEquals(28, downloads.only().second.sdk)
        updater.update()
        waitUntil { screens.isNotEmpty() }
        assertEquals(
            DocumentsContract.buildDocumentUri(
                UpdateInstallRule.STORAGE_AUTHORITY, "primary:Android/data/${context.packageName}/files/Download"
            ),
            screens.first().data
        )
    }

    @Test
    fun `when the folder does not open, the storage root, then the Files app, then the browser`() {
        val updater = offered(sdk = 33, accepts = { false })
        updater.updateAndWait()
        updater.update()
        waitUntil { updater.state.value.problem != UpdateProblem.NONE }
        assertEquals(3, screens.size)
        assertEquals("vnd.android.document/root", screens[1].type)
        assertTrue(screens[1].getBooleanExtra(UpdateInstallRule.EXTRA_SHOW_ADVANCED, false))
        assertTrue(screens[2].hasCategory(Intent.CATEGORY_APP_FILES))
        updater.state.value.let { s ->
            assertEquals(UpdateProblem.NO_INSTALL_SCREEN, s.problem)
            assertEquals(UpdateFallbackRule.NO_INSTALL_SCREEN, s.error)
            assertTrue(s.offerBrowser)
            assertEquals("Try again", s.actionLabel)
        }
        updater.useBrowser()
        assertEquals(listOf(UpdateRule.STABLE_APK_URL), opened)
    }

    @Test
    fun `on Android 7 Install opens the downloaded file itself`() {
        val updater = offered(sdk = 25)
        updater.updateAndWait()
        updater.update()
        waitUntil { screens.isNotEmpty() }
        val view = screens.single()
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals(UpdateInstallRule.APK_MIME, view.type)
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `a failed download is removed and offers Try again and the browser`() {
        github.routes[UpdateRule.STABLE_APK_URL] = 404 to "Not Found".toByteArray()
        val updater = offered()
        updater.updateAndWait()
        updater.state.value.let { s ->
            assertEquals(UpdateProblem.DOWNLOAD_FAILED, s.problem)
            assertTrue(s.offerBrowser)
            assertTrue(s.showCard)
            assertFalse(s.ready)
        }
        waitUntil { downloads.removed.isNotEmpty() }
        // Try again: a new download.
        github.routes[UpdateRule.STABLE_APK_URL] = 200 to apkBytes
        updater.updateAndWait()
        assertEquals(2, downloads.started.size)
        assertTrue(updater.state.value.ready)
    }

    @Test
    fun `a download that is not the published build is removed and the version looked at again`() {
        github.routes[UpdateRule.STABLE_APK_URL] = 200 to apkBytes.copyOf(apkBytes.size - 1)
        val updater = offered()
        github.asked.clear()
        updater.updateAndWait()
        assertEquals(UpdateProblem.MISMATCH, updater.state.value.problem)
        assertTrue(updater.state.value.offerBrowser)
        waitUntil { UpdateRule.STABLE_VERSION_URL in github.asked && downloads.removed.isNotEmpty() }
        assertTrue(downloads.entries.isEmpty())
    }

    @Test
    fun `a download removed by the person is said, with Try again`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        downloads.deleteByPerson(downloads.only().first)
        waitUntil { !updater.state.value.busy }
        hold.countDown()
        assertEquals(UpdateProblem.CANCELLED, updater.state.value.problem)
        assertTrue(updater.state.value.offerBrowser)
    }

    @Test
    fun `a download held back says it waits`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (_, entry) = downloads.only()
        entry.download = UpdateDownload(UpdateDownload.State.PAUSED, reason = DownloadManager.PAUSED_WAITING_FOR_NETWORK)
        waitUntil { updater.state.value.waiting }
        assertEquals(AppUpdater.WAITING_NOTE, appUpdateStatus(updater.state.value))
        hold.countDown()
        waitUntil { !updater.state.value.busy }
        assertTrue(updater.state.value.ready)
    }

    /**
     * Review of 18b0c68, U3: a download Android holds back (no connection, waiting to retry) may
     * wait for hours: the card offers Cancel and the browser, and a newer build is still seen.
     */
    @Test
    fun `a download held back can be cancelled, or swapped for the browser`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id, entry) = downloads.only()
        entry.download = UpdateDownload(UpdateDownload.State.PAUSED, reason = DownloadManager.PAUSED_WAITING_FOR_NETWORK)
        waitUntil { updater.state.value.waiting }
        updater.state.value.let { s ->
            assertTrue(s.canCancel)
            assertEquals("Cancel", s.actionLabel)
            assertTrue(s.offerBrowser)
        }
        // A check still runs: a newer build is seen.
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(43).toByteArray()
        updater.check()
        waitUntil { updater.state.value.latest?.versionCode == 43 }
        // Cancel (the same button): removed, back to Update.
        updater.update()
        waitUntil { !updater.state.value.busy && id in downloads.removed }
        assertTrue(id in downloads.removed)
        assertEquals("Update", updater.state.value.actionLabel)
        assertEquals(UpdateProblem.NONE, updater.state.value.problem)
        hold.countDown()

        // The browser while held back: the download goes, the browser gets it.
        val hold2 = CountDownLatch(1)
        downloads.hold = hold2
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id2, entry2) = downloads.only()
        entry2.download = UpdateDownload(UpdateDownload.State.PAUSED, reason = DownloadManager.PAUSED_WAITING_TO_RETRY)
        waitUntil { updater.state.value.waiting }
        updater.useBrowser()
        waitUntil { id2 in downloads.removed }
        assertTrue(id2 in downloads.removed)
        assertFalse(updater.state.value.busy)
        assertEquals(listOf(UpdateRule.STABLE_APK_URL), opened)
        hold2.countDown()
    }

    /** Review of 18b0c68, U3: hidden, a running download is looked at slowly, and at once when the app shows. */
    @Test
    fun `a download is looked at slowly while the app is hidden, and at once when it shows`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = updater(slowPollMs = 60_000)
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        updater.onAppHidden()
        // A fast look already under way ends first (the main looper runs it).
        waitUntil(400) { false }
        hold.countDown()
        waitUntil(1500) { updater.state.value.ready }
        assertFalse("hidden: not looked at again within the slow interval", updater.state.value.ready)
        updater.onAppShown()
        waitUntil { updater.state.value.ready }
        assertTrue(updater.state.value.ready)
        // Checked only once the app showed (the look the app's showing woke): no notification.
        val shade = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        assertEquals(0, shade.allNotifications.size)
    }

    /**
     * Review of 5ab6fb0, finding 1: a download asked for with no connection stays pending (never
     * "paused"); with no bytes for a while it counts as held back: Cancel and the browser. One that
     * has bytes does not. Cancel, then Update at once: the old download is gone before the new starts.
     */
    @Test
    fun `a download Android has not started counts as held back after a while`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id, entry) = downloads.only()
        entry.download = UpdateDownload(UpdateDownload.State.WAITING, bytes = 1000L, total = 5000L)
        waitUntil(800) { false }
        assertFalse(updater.state.value.waiting)
        entry.download = UpdateDownload(UpdateDownload.State.WAITING)
        waitUntil { updater.state.value.waiting }
        updater.state.value.let { s ->
            assertTrue(s.canCancel)
            assertEquals("Cancel", s.actionLabel)
            assertTrue(s.offerBrowser)
            assertEquals(AppUpdater.WAITING_NOTE, appUpdateStatus(s))
        }
        updater.update()
        assertFalse(updater.state.value.busy)
        hold.countDown()
        updater.update()
        waitUntil { downloads.started.size == 2 }
        assertTrue(downloads.removedAtStart.toString(), id in downloads.removedAtStart[1])
        waitUntil { updater.state.value.ready }
        assertTrue(updater.state.value.ready)
    }

    /** Review of 5ab6fb0, finding 4: Cancel works also when the last check found nothing to offer. */
    @Test
    fun `a held back download can be cancelled after a check found nothing`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id, entry) = downloads.only()
        entry.download = UpdateDownload(UpdateDownload.State.PAUSED, reason = DownloadManager.PAUSED_WAITING_FOR_NETWORK)
        waitUntil { updater.state.value.waiting }
        github.routes.remove(UpdateRule.STABLE_VERSION_URL)
        updater.check()
        waitUntil { updater.state.value.latest == null && !updater.state.value.checking }
        assertTrue(updater.state.value.canCancel)
        updater.update()
        waitUntil { id in downloads.removed }
        assertTrue(id in downloads.removed)
        assertFalse(updater.state.value.busy)
        hold.countDown()
    }

    /**
     * Review of 5ab6fb0, finding 3: a newer build seen while the download was held back: the old
     * one, once finished, is removed and never announced; the card offers the newer.
     */
    @Test
    fun `a download overtaken by a newer build is removed, not announced`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id, entry) = downloads.only()
        entry.download = UpdateDownload(UpdateDownload.State.PAUSED, reason = DownloadManager.PAUSED_WAITING_FOR_NETWORK)
        waitUntil { updater.state.value.waiting }
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(43).toByteArray()
        updater.check()
        waitUntil { updater.state.value.latest?.versionCode == 43 }
        updater.onAppHidden()
        hold.countDown()
        waitUntil { id in downloads.removed }
        assertTrue(id in downloads.removed)
        updater.state.value.let { s ->
            assertFalse(s.busy)
            assertFalse(s.ready)
            assertEquals(0, s.readyCode)
            assertEquals("Update", s.actionLabel)
        }
        val shade = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        assertEquals(0, shade.allNotifications.size)
    }

    /**
     * The update tester, 28 Dec 2026: a ready download's file deleted behind the download manager's
     * back (it still says finished) turned up as an empty Download folder in Files. Now the card goes
     * back to Update when the app shows, and Open Files fetches it again.
     */
    @Test
    fun `a ready download whose file is gone is noticed though the download manager says finished`() {
        val updater = offered()
        updater.updateAndWait()
        assertTrue(updater.state.value.ready)
        val first = downloads.only().first
        downloads.deleteFileOnly(first)
        updater.onAppShown()
        waitUntil { !updater.state.value.ready }
        assertEquals("Update", updater.state.value.actionLabel)
        waitUntil { first in downloads.removed }
        assertTrue(first in downloads.removed)

        updater.updateAndWait()
        assertTrue(updater.state.value.ready)
        downloads.deleteFileOnly(downloads.only().first)
        updater.update()
        waitUntil { downloads.started.size == 3 }
        waitUntil { updater.state.value.ready }
        assertTrue(updater.state.value.ready)
        assertTrue(screens.isEmpty())

        // A restart with the file gone: Update, not a dead Open Files.
        downloads.deleteFileOnly(downloads.only().first)
        val again = updater()
        waitUntil { !again.state.value.busy }
        assertFalse(again.state.value.ready)
    }

    /**
     * Review of 5ab6fb0, finding 2: Android's DOWNLOAD_COMPLETE wakes the check at once (a frozen
     * process never reaches its slow look); with no updater in the process (the app was closed), a
     * finished download is announced and checked when the app opens. Another id does nothing.
     */
    @Test
    fun `the download manager's completion is acted on at once`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = updater(slowPollMs = 60_000)
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id, entry) = downloads.only()
        updater.onAppHidden()
        waitUntil(400) { false }
        hold.countDown()
        waitUntil { entry.download.state == UpdateDownload.State.DONE }
        waitUntil(600) { false }
        assertFalse("not looked at again by itself within the slow interval", updater.state.value.ready)
        var done = 0
        UpdateDownloadReceiver().onReceive(
            context, Intent(DownloadManager.ACTION_DOWNLOAD_COMPLETE).putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, id)
        )
        AppUpdater.onDownloadComplete(context, id + 1, { done++ }, downloads)
        assertEquals(1, done)
        waitUntil { updater.state.value.ready }
        assertTrue(updater.state.value.ready)
        val shade = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        assertTrue(shade.allNotifications.map { shadowOf(it).contentTitle?.toString() }.contains("FTATube update downloaded"))
        updater.onAppShown()
        assertEquals(0, shade.allNotifications.size)
    }

    @Test
    fun `with the app closed, the download manager's completion is announced`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = updater(slowPollMs = 60_000)
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        val (id, entry) = downloads.only()
        AppUpdater.forgetLiveForTests()
        hold.countDown()
        waitUntil { entry.download.state == UpdateDownload.State.DONE }
        var done = 0
        AppUpdater.onDownloadComplete(context, id, { done++ }, downloads)
        waitUntil { done > 0 }
        assertEquals(1, done)
        val shade = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        val texts = shade.allNotifications.map { shadowOf(it).contentText?.toString() }
        assertTrue(texts.toString(), "Open FTATube to check and install version 42." in texts)
    }

    /** Review of 18b0c68, U7: ready while the app is hidden: "FTATube update downloaded", gone when the app shows. */
    @Test
    fun `a download ready while the app is hidden says so in a notification`() {
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val updater = offered()
        updater.update()
        waitUntil { downloads.entries.isNotEmpty() }
        // Hidden, with the slow look short (200 ms in these tests).
        updater.onAppHidden()
        hold.countDown()
        waitUntil { updater.state.value.ready }
        val shade = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        val shown = shade.allNotifications.map { shadowOf(it).contentTitle?.toString() }
        assertTrue(shown.toString(), "FTATube update downloaded" in shown)
        updater.onAppShown()
        assertEquals(0, shade.allNotifications.size)
    }

    /**
     * Review of 18b0c68, U4: no answer from Android's download manager is not "removed": a ready
     * download stays (Open Files still opens), and a download of an older build is removed before
     * the new one starts (DownloadManager would name the new file "-1").
     */
    @Test
    fun `no answer from the download manager is not taken for a removed download`() {
        val updater = offered()
        updater.updateAndWait()
        assertTrue(updater.state.value.ready)
        val id = downloads.only().first
        downloads.failQuery = true
        updater.onAppShown()
        waitUntil(800) { false }
        assertTrue(updater.state.value.ready)
        updater.update()
        waitUntil { screens.isNotEmpty() }
        assertEquals(Intent.ACTION_VIEW, screens.first().action)
        assertFalse(id in downloads.removed)
        downloads.failQuery = false

        // A newer build: the old download goes before the new one starts.
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(43).toByteArray()
        updater.check()
        waitUntil { updater.state.value.latest?.versionCode == 43 }
        updater.updateAndWait()
        assertEquals(2, downloads.removedAtStart.size)
        assertTrue(downloads.removedAtStart[1].toString(), id in downloads.removedAtStart[1])
    }

    @Test
    fun `Android's download manager turned off, or no storage, is said and offers the browser`() {
        downloads.failStart = IllegalArgumentException("Unknown URL content://downloads/my_downloads")
        val updater = offered()
        updater.updateAndWait()
        assertEquals(UpdateProblem.NO_DOWNLOADER, updater.state.value.problem)
        assertTrue(updater.state.value.offerBrowser)
        downloads.failStart = IllegalStateException("Failed to get external storage files directory")
        updater.updateAndWait()
        assertEquals(UpdateProblem.NO_STORAGE, updater.state.value.problem)
    }

    @Test
    fun `a checked download is ready again after a restart, and a running one is followed`() {
        val first = offered()
        first.updateAndWait()
        assertTrue(first.state.value.ready)
        // The app closed and opened again: ready at once, nothing fetched again.
        val again = updater()
        waitUntil { again.state.value.readyCode == 42 }
        assertTrue(again.state.value.ready)
        assertEquals(1, downloads.started.size)

        // A download still running when the app closed is followed by the next start.
        context.getSharedPreferences("app_update", Context.MODE_PRIVATE).edit().clear().commit()
        downloads.entries.clear()
        val hold = CountDownLatch(1)
        downloads.hold = hold
        val running = offered()
        running.update()
        val prefs = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
        waitUntil { prefs.contains("download_id") }
        val next = updater()
        assertTrue(next.state.value.busy)
        hold.countDown()
        waitUntil { next.state.value.ready }
        assertEquals(2, downloads.started.size)
    }

    @Test
    fun `a ready download deleted meanwhile turns the card back to Update, and Open Files fetches it again`() {
        val updater = offered()
        updater.updateAndWait()
        assertTrue(updater.state.value.ready)
        downloads.deleteByPerson(downloads.only().first)
        updater.onAppShown()
        waitUntil { !updater.state.value.ready }
        assertEquals("Update", updater.state.value.actionLabel)

        // Deleted while the card still said Open Files: downloaded again rather than a dead button.
        updater.updateAndWait()
        assertTrue(updater.state.value.ready)
        downloads.deleteByPerson(downloads.only().first)
        updater.update()
        waitUntil { downloads.started.size == 3 }
        waitUntil { updater.state.value.ready }
        assertTrue(screens.isEmpty())
    }

    @Test
    fun `a download of a build already installed is removed at start`() {
        val updater = offered()
        updater.updateAndWait()
        val id = downloads.only().first
        // Installed from elsewhere (the browser): this start is 42 itself.
        updater(installedCode = 42)
        waitUntil { id in downloads.removed }
        assertTrue(downloads.entries.isEmpty())
    }

    @Test
    fun `after the update the download is forgotten`() {
        val updater = offered()
        updater.updateAndWait()
        AppUpdater.onPackageReplaced(context)
        val prefs = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
        assertEquals(-1L, prefs.getLong("download_id", -1L))
        assertFalse(prefs.contains("download_code"))
    }

    @Test
    fun `a download signed with another key never reaches the install screen`() {
        val updater = offered(apkCheck = { false })
        updater.updateAndWait()
        assertEquals(UpdateProblem.NOT_OFFICIAL, updater.state.value.problem)
        assertFalse(updater.state.value.offerBrowser)
        assertEquals("Try again", updater.state.value.actionLabel)
        assertTrue(screens.isEmpty())
    }

    @Test
    fun `without a browser it says so, and does not offer the browser again`() {
        val updater = AppUpdater(
            context, scope, github.client, installedCode = 40, installedName = "dev", official = true,
            openUrl = { false }, downloads = downloads
        )
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.later()
        updater.useBrowser()
        updater.state.value.let { s ->
            assertEquals(UpdateFallbackRule.NO_BROWSER, s.error)
            assertFalse(s.offerBrowser)
            assertEquals(0, s.sentToBrowser)
            assertTrue("the failure shows even after Later", s.showCard)
        }
    }

    @Test
    fun `nothing is downloaded or opened when no newer build is offered`() {
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(40).toByteArray()
        val updater = updater()
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.useBrowser()
        updater.update()
        assertTrue(opened.isEmpty())
        assertTrue(downloads.started.isEmpty())
        assertFalse(updater.state.value.busy)
    }
}
