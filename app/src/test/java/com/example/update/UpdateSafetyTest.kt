package com.example.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Looper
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import java.io.File

/**
 * Safer updates: only a copy signed with StreamShield's key is offered one, a download must be
 * StreamShield signed with that key too, and the release notices come with the same check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateSafetyTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** A stand-in certificate (the real one is public too, but its bytes are not needed here). */
    private val cert = "a certificate".toByteArray()
    private val certHash = AppSigning.sha256Hex(cert)

    @Before
    fun clean() {
        context.getSharedPreferences("app_update", Context.MODE_PRIVATE).edit().clear()
            // Test builds (UpdateRule.VERSION_URL); releases have tests of their own (UpdateChannelTest).
            .putString("channel", "nightly").commit()
    }

    @After
    fun stop() {
        scope.coroutineContext[Job]?.cancel()
    }

    @Test
    fun `the official fingerprint is the published key's, in one form`() {
        assertTrue(AppSigning.OFFICIAL_CERT_SHA256.matches(Regex("[0-9a-f]{64}")))
        assertEquals(
            AppSigning.OFFICIAL_CERT_SHA256,
            AppSigning.normalize("CA:5B:D1:DC:4C:F8:05:F1:1F:A4:C1:6A:E1:F9:8A:07:E8:4B:9C:EF:AE:B7:94:14:F1:4F:33:C6:83:B6:C0:86")
        )
    }

    @Test
    fun `signers match only when every one is the expected certificate`() {
        assertTrue(AppSigning.isOfficial(listOf(cert), certHash))
        assertTrue(AppSigning.isOfficial(listOf(cert), certHash.uppercase()))
        assertFalse(AppSigning.isOfficial(listOf("another".toByteArray()), certHash))
        assertFalse(AppSigning.isOfficial(emptyList(), certHash))
        assertFalse(AppSigning.isOfficial(listOf(cert, "another".toByteArray()), certHash))
        // Any other certificate is not the official key.
        assertFalse(AppSigning.isOfficial(listOf(cert)))
    }

    private fun signed(packageName: String, vararg certs: ByteArray): PackageInfo = PackageInfo().apply {
        this.packageName = packageName
        signingInfo = Shadow.newInstanceOf(SigningInfo::class.java).also { info ->
            Shadow.extract<ShadowSigningInfo>(info).setSignatures(certs.map { Signature(it) }.toTypedArray())
        }
    }

    @Test
    fun `this copy's key is read from Android`() {
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).signingInfo =
            signed(context.packageName, cert).signingInfo
        assertEquals(true, AppSigning.installedIsOfficial(context, certHash))
        assertEquals(false, AppSigning.installedIsOfficial(context))
    }

    @Test
    fun `a downloaded APK must be StreamShield signed with the key`() {
        val apk = File(context.cacheDir, "test.apk").apply { writeText("not really an apk") }
        assertFalse("Android can't read it as an APK", AppSigning.apkIsOfficial(context, apk, certHash))
        shadowOf(context.packageManager).setPackageArchiveInfo(apk.absolutePath, signed(context.packageName, cert))
        assertTrue(AppSigning.apkIsOfficial(context, apk, certHash))
        assertFalse(AppSigning.apkIsOfficial(context, apk, AppSigning.sha256Hex("another".toByteArray())))
        shadowOf(context.packageManager).setPackageArchiveInfo(apk.absolutePath, signed("com.someone.else", cert))
        assertFalse("another app, even with the right key", AppSigning.apkIsOfficial(context, apk, certHash))
    }

    @Test
    fun `an archive's certificates are asked for the way every Android version reads them`() {
        // Android 9, 10 and the first Android 13 release read an archive's certificates only for
        // GET_SIGNATURES; GET_SIGNING_CERTIFICATES alone gave no signingInfo there.
        @Suppress("DEPRECATION")
        val signatures = PackageManager.GET_SIGNATURES
        listOf(24, 26, 27, 28, 29, 30, 31, 33, 34, 35, 36).forEach { sdk ->
            assertTrue("API $sdk", AppSigning.archiveFlags(sdk) and signatures != 0)
        }
        listOf(28, 29, 33, 36).forEach { sdk ->
            assertTrue("API $sdk", AppSigning.archiveFlags(sdk) and PackageManager.GET_SIGNING_CERTIFICATES != 0)
        }
        assertEquals(0, AppSigning.archiveFlags(27) and PackageManager.GET_SIGNING_CERTIFICATES)
    }

    @Test
    fun `without signingInfo the signatures Android gave are read`() {
        @Suppress("DEPRECATION")
        val info = PackageInfo().apply {
            packageName = context.packageName
            signatures = arrayOf(Signature(cert))
        }
        assertNull(info.signingInfo)
        assertEquals(listOf(certHash), AppSigning.signers(info)?.map { AppSigning.sha256Hex(it) })
        val apk = File(context.cacheDir, "old-android.apk").apply { writeText("x") }
        shadowOf(context.packageManager).setPackageArchiveInfo(apk.absolutePath, info)
        assertTrue(AppSigning.apkIsOfficial(context, apk, certHash))
        assertFalse(AppSigning.apkIsOfficial(context, apk))
        // Neither: Android said nothing about the signers.
        assertNull(AppSigning.signers(PackageInfo()))
    }

    @Test
    fun `when Android won't say which key signed this copy, nothing is offered and the next check asks again`() {
        val github = FakeGitHub().apply {
            routes[UpdateRule.VERSION_URL] = 200 to versionJson(42).toByteArray()
            routes[NoticeRule.NOTICE_URL] = 200 to noticeJson.toByteArray()
        }
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val answer = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        val updater = AppUpdater(
            context, scope, github.client, installedCode = 40, installedName = "dev",
            installedKey = { asked.incrementAndGet(); answer.get() }
        )
        waitUntil { asked.get() >= 1 }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(updater.state.value.officialKey)
        // Known of from an earlier start: still not "Up to date" while the key is unknown.
        val newer = UpdateRule.parse(versionJson(42))
        assertEquals("Checking…", appUpdateStatus(updater.state.value.copy(latest = newer, lastCheckAt = 1L)))

        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.state.value.let { s ->
            assertNull(s.officialKey)
            assertTrue(asked.get() >= 2)
            assertFalse(UpdateRule.VERSION_URL in github.asked)
            assertFalse(s.available || s.showCard)
            // Not counted as the day's check: the next hourly look tries again.
            assertTrue(s.checkFailed)
            assertEquals(0L, s.lastCheckAt)
            assertEquals("n1", s.notice?.id)
            assertEquals("Couldn't tell which key signed this copy; tries again later", appUpdateStatus(s))
        }

        answer.set(true)
        updater.check()
        waitUntil { !updater.state.value.checking }
        updater.state.value.let { s ->
            assertEquals(true, s.officialKey)
            assertTrue(s.available)
            assertEquals("Version 42 is available", appUpdateStatus(s))
        }
    }

    @Test
    fun `Settings never says up to date while the key is not known`() {
        val newer = UpdateRule.parse(versionJson(42))
        val unknown = UpdateUiState(installedCode = 40, officialKey = null, latest = newer, lastCheckAt = 1L)
        assertEquals("Checking…", appUpdateStatus(unknown))
        assertEquals("Version 42 is available", appUpdateStatus(unknown.copy(officialKey = true)))
        assertEquals("Signed with another key: updates come from where this copy came from", appUpdateStatus(unknown.copy(officialKey = false)))
        assertTrue(appUpdateStatus(unknown.copy(officialKey = true, latest = UpdateRule.parse(versionJson(40)))).startsWith("Up to date · checked "))
        assertEquals("Built outside GitHub: no updates from here", appUpdateStatus(unknown.copy(installedCode = 1)))
    }

    private val noticeJson = """{"notices":[{"id":"n1","text":"Videos may not start; fixed in 48.","fixedIn":48},{"id":"n2","text":"Second note."}]}"""

    @Test
    fun `a copy signed with another key checks the notices but is never offered an update`() {
        val github = FakeGitHub().apply {
            routes[UpdateRule.VERSION_URL] = 200 to versionJson().toByteArray()
            routes[NoticeRule.NOTICE_URL] = 200 to noticeJson.toByteArray()
        }
        val updater = AppUpdater(context, scope, github.client, installedCode = 40, installedName = "dev", official = false)
        updater.check()
        waitUntil { !updater.state.value.checking }
        val s = updater.state.value
        assertFalse(UpdateRule.VERSION_URL in github.asked)
        assertTrue(NoticeRule.NOTICE_URL in github.asked)
        assertEquals("n1", s.notice?.id)
        assertFalse(s.available || s.showCard)
        assertFalse(s.checkFailed)
        assertTrue(s.lastCheckAt > 0L)
        updater.update()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(updater.state.value.busy)
        assertFalse(UpdateRule.APK_URL in github.asked)
    }

    @Test
    fun `notices are shown, dismissed for good, kept on failure and cleared when the file goes`() {
        val github = FakeGitHub().apply {
            routes[UpdateRule.VERSION_URL] = 200 to versionJson(40).toByteArray()
            routes[NoticeRule.NOTICE_URL] = 200 to noticeJson.toByteArray()
        }
        val updater = AppUpdater(context, scope, github.client, installedCode = 40, installedName = "dev", official = true)
        updater.check()
        waitUntil { !updater.state.value.checking }
        assertEquals("n1", updater.state.value.notice?.id)
        updater.dismissNotice("n1")
        assertEquals("n2", updater.state.value.notice?.id)
        // A new start: the list and the dismissal were kept.
        val again = AppUpdater(context, scope, github.client, installedCode = 40, installedName = "dev", official = true)
        assertEquals("n2", again.state.value.notice?.id)
        // GitHub answering badly: silent, the last list stays.
        github.routes[NoticeRule.NOTICE_URL] = 500 to "oops".toByteArray()
        again.check()
        waitUntil { !again.state.value.checking }
        assertEquals("n2", again.state.value.notice?.id)
        // The file removed: no notice.
        github.routes.remove(NoticeRule.NOTICE_URL)
        again.check()
        waitUntil { !again.state.value.checking }
        assertNull(again.state.value.notice)
        // Fixed in this build: the first notice is not shown to version 48.
        github.routes[NoticeRule.NOTICE_URL] = 200 to noticeJson.toByteArray()
        context.getSharedPreferences("app_update", Context.MODE_PRIVATE).edit().clear().commit()
        val fixed = AppUpdater(context, scope, github.client, installedCode = 48, installedName = "dev", official = true)
        fixed.check()
        waitUntil { !fixed.state.value.checking }
        assertEquals("n2", fixed.state.value.notice?.id)
    }

    private lateinit var downloads: FakeDownloads

    private fun updateWith(apkCheck: (File) -> Boolean): Pair<AppUpdater, FakeGitHub> {
        val github = FakeGitHub().apply {
            routes[UpdateRule.VERSION_URL] = 200 to versionJson(42).toByteArray()
            routes[UpdateRule.APK_URL] = 200 to apkBytes
        }
        downloads = FakeDownloads(github.client, kotlin.io.path.createTempDirectory("dl").toFile())
        val updater = AppUpdater(
            context, scope, github.client, installedCode = 40, installedName = "dev", official = true,
            apkIsOfficial = apkCheck, downloads = downloads, sdk = 35, openScreen = { true }, pollMs = 50
        )
        updater.check()
        waitUntil { !updater.state.value.checking }
        assertTrue(updater.state.value.available)
        updater.update()
        assertTrue(updater.state.value.busy)
        waitUntil { !updater.state.value.busy }
        return updater to github
    }

    @Test
    fun `a download signed with another key is removed, never offered to install`() {
        var checked: File? = null
        val (updater, github) = updateWith { checked = it; false }
        assertTrue(UpdateRule.APK_URL in github.asked)
        // The size and SHA-256 matched, so the signature was looked at, and refused.
        assertTrue(checked != null)
        assertEquals(UpdateFallbackRule.NOT_OFFICIAL, updater.state.value.error)
        // The browser would bring the same file: not offered.
        assertFalse(updater.state.value.offerBrowser)
        assertFalse(updater.state.value.ready)
        assertFalse("the checked copy is deleted", checked!!.exists())
        waitUntil { downloads.removed.isNotEmpty() }
        assertEquals("the download is removed from the phone", 1, downloads.removed.size)
        assertTrue(downloads.entries.isEmpty())
    }

    @Test
    fun `a download signed with the key is ready to install`() {
        var checked: File? = null
        var length = 0L
        val (updater, _) = updateWith { checked = it; length = it.length(); true }
        assertEquals(apkBytes.size.toLong(), length)
        assertFalse("the checked copy is deleted", checked!!.exists())
        updater.state.value.let { s ->
            assertEquals("", s.error)
            assertEquals(42, s.readyCode)
            assertTrue(s.ready && s.showCard)
            assertEquals("Open Files", s.actionLabel)
        }
        assertTrue(downloads.removed.isEmpty())
        assertEquals(1, downloads.entries.size)
    }

    @Test
    fun `the app holds no install permission and still hears that it was updated`() {
        // Google Play Protect blocked new builds holding REQUEST_INSTALL_PACKAGES (December 2026):
        // none of the install permissions comes back, whatever a library's manifest says.
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS
        )
        val asked = info.requestedPermissions.orEmpty().toList()
        assertTrue("the merged manifest was read", "android.permission.INTERNET" in asked)
        listOf(
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
            "android.permission.REQUEST_DELETE_PACKAGES"
        ).forEach { assertFalse(it, it in asked) }
        val receivers = info.receivers.orEmpty().map { it.name }
        assertFalse(receivers.any { it.endsWith(".update.UpdateInstallReceiver") })
        assertTrue("\"FTATube updated\" still comes", receivers.any { it.endsWith(".update.PackageReplacedReceiver") })
    }

    @Test
    fun `Download in browser instead hands the APK address to the default browser`() {
        val browser = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = "org.example.browser"
                name = "org.example.browser.Main"
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "org.example.browser" }
            }
        }
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(UpdateRule.STABLE_APK_URL))
            .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        shadowOf(context.packageManager).addResolveInfoForIntent(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com/"))
                .addCategory(android.content.Intent.CATEGORY_BROWSABLE),
            browser
        )
        shadowOf(context.packageManager).addResolveInfoForIntent(view.setPackage("org.example.browser"), browser)
        assertTrue(AppUpdater.openInBrowser(context, UpdateRule.STABLE_APK_URL))
        val started = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals(UpdateRule.STABLE_APK_URL, started.dataString)
        assertEquals("org.example.browser", started.`package`)
        assertTrue(started.flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
