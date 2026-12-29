package com.example.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Looper
import android.provider.Settings
import java.time.Duration
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.appUpdateStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The in-app update in steps (28 Dec 2026, Android always asks): the "Install unknown apps" page,
 * Android's confirmation, its answers, and "Download in browser instead" whenever the app cannot
 * finish.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateFlowTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app get() = context as Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val opened = mutableListOf<String>()

    @Before
    fun clean() {
        context.getSharedPreferences("app_update", Context.MODE_PRIVATE).edit().clear().commit()
        AppUpdater.installFailures.value = null
        AppUpdater.confirmations.value = null
        while (shadowOf(app).nextStartedActivity != null) Unit
    }

    @After
    fun stop() {
        scope.coroutineContext[Job]?.cancel()
        AppUpdater.installFailures.value = null
        AppUpdater.confirmations.value = null
    }

    private fun offered(canInstall: Boolean, apk: Pair<Int, ByteArray> = 200 to apkBytes): AppUpdater {
        val github = FakeGitHub().apply {
            routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(42).toByteArray()
            routes[UpdateRule.STABLE_APK_URL] = apk
        }
        shadowOf(context.packageManager).setCanRequestPackageInstalls(canInstall)
        val updater = AppUpdater(
            context, scope, github.client, installedCode = 40, installedName = "dev", official = true,
            apkIsOfficial = { true }, openUrl = { opened += it; true }
        )
        updater.check()
        waitUntil { !updater.state.value.checking }
        assertTrue(updater.state.value.available)
        return updater
    }

    /** Update, up to Android's installer. */
    private fun installing(): AppUpdater {
        val updater = offered(canInstall = true)
        updater.update()
        waitUntil { updater.state.value.installing || updater.state.value.error.isNotEmpty() }
        assertTrue(updater.state.value.installing)
        assertEquals(1, context.packageManager.packageInstaller.allSessions.size)
        assertEquals(AppUpdater.CONFIRM_HINT, appUpdateStatus(updater.state.value))
        return updater
    }

    private fun answer(status: Int, message: String? = null, confirm: Intent? = null) {
        val intent = Intent(AppUpdater.ACTION_INSTALL_STATUS).putExtra(PackageInstaller.EXTRA_STATUS, status)
        if (message != null) intent.putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, message)
        if (confirm != null) intent.putExtra(Intent.EXTRA_INTENT, confirm)
        UpdateInstallReceiver().onReceive(context, intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `installs not allowed after Android's page, so the browser is offered`() {
        val updater = offered(canInstall = false)
        updater.update()
        val page = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, page.action)
        assertTrue(updater.state.value.needsPermission)
        assertFalse(updater.state.value.offerBrowser)
        // Coming back without leaving (Android's page not shown yet) changes nothing.
        updater.onAppShown()
        assertTrue(updater.state.value.needsPermission)
        updater.onAppHidden()
        updater.onAppShown()
        updater.state.value.let { s ->
            assertFalse(s.needsPermission)
            assertEquals(UpdateProblem.PERMISSION_OFF, s.problem)
            assertEquals(UpdateFallbackRule.PERMISSION_OFF, s.error)
            assertTrue(s.offerBrowser)
            assertTrue(s.showCard)
        }
        updater.useBrowser()
        assertEquals(listOf(UpdateRule.STABLE_APK_URL), opened)
        updater.state.value.let { s ->
            assertEquals(42, s.sentToBrowser)
            assertEquals(UpdateProblem.NONE, s.problem)
            assertEquals(AppUpdater.BROWSER_HINT, appUpdateStatus(s))
        }
        assertTrue(context.packageManager.packageInstaller.allSessions.isEmpty())
    }

    @Test
    fun `installs allowed on Android's page, and the update goes on by itself`() {
        val updater = offered(canInstall = false)
        updater.update()
        updater.onAppHidden()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        updater.onAppShown()
        waitUntil { updater.state.value.installing || updater.state.value.error.isNotEmpty() }
        assertTrue(updater.state.value.installing)
        assertEquals(UpdateProblem.NONE, updater.state.value.problem)
    }

    @Test
    fun `Android's confirmation shows while the app is in front, else when it comes back`() {
        val updater = installing()
        val confirm = Intent("android.content.pm.action.CONFIRM_INSTALL")
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm = confirm)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)

        // Hidden when Android asks: shown once the app is back.
        updater.onAppHidden()
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm = confirm)
        assertNull(shadowOf(app).nextStartedActivity)
        updater.onAppShown()
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)
        assertTrue(updater.state.value.installing)
    }

    @Test
    fun `cancelled in Android's confirmation, so Try again and the browser`() {
        val updater = installing()
        answer(PackageInstaller.STATUS_FAILURE_ABORTED)
        updater.state.value.let { s ->
            assertFalse(s.installing)
            assertEquals(UpdateProblem.CANCELLED, s.problem)
            assertEquals(UpdateFallbackRule.CANCELLED, s.error)
            assertTrue(s.offerBrowser)
            assertEquals(UpdateFallbackRule.CANCELLED, appUpdateStatus(s))
        }
        // Try again goes through the app again.
        updater.update()
        waitUntil { updater.state.value.installing || updater.state.value.error.isNotEmpty() }
        assertTrue(updater.state.value.installing)
        assertEquals("", updater.state.value.error)
    }

    @Test
    fun `refused by Android or Google Play Protect, said plainly, and the browser offered`() {
        val updater = installing()
        answer(PackageInstaller.STATUS_FAILURE_BLOCKED, message = "INSTALL_FAILED_VERIFICATION_FAILURE")
        updater.state.value.let { s ->
            assertEquals(UpdateProblem.INSTALL_FAILED, s.problem)
            assertTrue(s.error.startsWith(UpdateFallbackRule.STOPPED))
            assertTrue(s.offerBrowser)
        }
        updater.useBrowser()
        assertEquals(listOf(UpdateRule.STABLE_APK_URL), opened)
    }

    @Test
    fun `a Google Play Protect block reported as aborted is not called a cancel`() {
        val updater = installing()
        // What Android 17 sent for "Harmful app blocked" (emulator, 28 Dec 2026).
        answer(
            PackageInstaller.STATUS_FAILURE_ABORTED,
            message = "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed for file:///data/app/vmdl178152269.tmp"
        )
        updater.state.value.let { s ->
            assertFalse(s.installing)
            assertEquals(UpdateProblem.INSTALL_FAILED, s.problem)
            assertEquals(UpdateFallbackRule.STOPPED + ".", s.error)
            assertTrue(s.offerBrowser)
        }
    }

    @Test
    fun `Android's confirmation left behind with Home is shown again when the app comes back`() {
        val updater = installing()
        val confirm = Intent("android.content.pm.action.CONFIRM_INSTALL")
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm = confirm)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)
        // Android's dialog takes the focus; Home on it, then FTATube from the launcher (the focus
        // back as the app comes back): the session still waits.
        updater.onWindowFocus(false)
        updater.onAppHidden()
        updater.onAppShown()
        updater.onWindowFocus(true)
        assertNull("not at once: Android's answer to a cancel may still come", shadowOf(app).nextStartedActivity)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", startedWithin(5000)?.action)
        assertTrue(updater.state.value.installing)
        // A cancel there still ends it with Try again and the browser.
        answer(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals(UpdateProblem.CANCELLED, updater.state.value.problem)
    }

    /**
     * Review of 5308de4..cb33eb7, finding 2: the screen off and on with Android's dialog still up
     * (the app stopped and started under it, the dialog keeps the focus): no second dialog on it.
     */
    @Test
    fun `Android's confirmation still up after the screen went off is not stacked`() {
        val updater = installing()
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm = Intent("android.content.pm.action.CONFIRM_INSTALL"))
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)
        updater.onWindowFocus(false)
        updater.onAppHidden()
        updater.onAppShown()
        assertNull("the dialog above keeps the focus: not shown again", startedWithin(4500))
        assertTrue(updater.state.value.installing)
    }

    /**
     * Update tapped in Android's dialog (the focus back to the app while it stayed in front), then
     * Home and back while Android installs or Play Protect scans: the answered dialog is not shown
     * again (a Cancel on it would have aborted the approved update).
     */
    @Test
    fun `an answered confirmation is not shown again`() {
        val updater = installing()
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm = Intent("android.content.pm.action.CONFIRM_INSTALL"))
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)
        updater.onWindowFocus(false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))
        updater.onWindowFocus(true)
        updater.onAppHidden()
        updater.onWindowFocus(false)
        updater.onAppShown()
        updater.onWindowFocus(true)
        assertNull(startedWithin(4500))
        assertTrue(updater.state.value.installing)
    }

    /**
     * Review of 8656fd0, H3: the confirmation left behind the app, then one of the app's own sheets
     * (or the shade) takes the focus and gives it back: that is not the person's answer, and the
     * confirmation is shown again the next time the app comes back.
     */
    @Test
    fun `the app's own sheet is not an answer to Android's confirmation`() {
        val updater = installing()
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, confirm = Intent("android.content.pm.action.CONFIRM_INSTALL"))
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)
        updater.onWindowFocus(false)
        updater.onAppHidden()
        updater.onAppShown()
        updater.onWindowFocus(true)
        // A sheet of the app's own opens at once: the look finds a window above the app.
        updater.onWindowFocus(false)
        assertNull(startedWithin(3500))
        updater.onWindowFocus(true)
        updater.onWindowFocus(false)
        updater.onAppHidden()
        updater.onAppShown()
        updater.onWindowFocus(true)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", startedWithin(5000)?.action)
        assertTrue(updater.state.value.installing)
    }

    /** Android's answer sent twice (a cancel, seen 4 ms apart), or a stale one: only an install under way takes it. */
    @Test
    fun `an answer while nothing installs is dropped`() {
        val updater = installing()
        answer(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals(UpdateProblem.CANCELLED, updater.state.value.problem)
        answer(PackageInstaller.STATUS_FAILURE_BLOCKED, message = "INSTALL_FAILED_VERIFICATION_FAILURE")
        assertEquals("the second answer changes nothing", UpdateProblem.CANCELLED, updater.state.value.problem)
        assertEquals(UpdateFallbackRule.CANCELLED, updater.state.value.error)
    }

    /** The next activity Android was asked to start within [ms] of the app's clock, or null. */
    private fun startedWithin(ms: Long): Intent? {
        var started: Intent? = null
        var waited = 0L
        while (started == null && waited < ms) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            Thread.sleep(20)
            waited += 200
            started = shadowOf(app).nextStartedActivity
        }
        return started
    }

    @Test
    fun `a failed download offers the browser`() {
        val updater = offered(canInstall = true, apk = 404 to "Not Found".toByteArray())
        updater.update()
        waitUntil { !updater.state.value.busy }
        updater.state.value.let { s ->
            assertEquals(UpdateProblem.DOWNLOAD_FAILED, s.problem)
            assertTrue(s.offerBrowser)
            assertTrue(s.showCard)
        }
        assertTrue(context.packageManager.packageInstaller.allSessions.isEmpty())
    }

    @Test
    fun `without a browser it says so, and does not offer the browser again`() {
        val github = FakeGitHub().apply { routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(42).toByteArray() }
        val updater = AppUpdater(
            context, scope, github.client, installedCode = 40, installedName = "dev", official = true,
            openUrl = { false }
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
    fun `nothing is opened or installed when no newer build is offered`() {
        val github = FakeGitHub().apply { routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(40).toByteArray() }
        val updater = AppUpdater(
            context, scope, github.client, installedCode = 40, installedName = "dev", official = true,
            openUrl = { opened += it; true }
        )
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.useBrowser()
        updater.update()
        assertTrue(opened.isEmpty())
        assertFalse(updater.state.value.busy)
    }
}
