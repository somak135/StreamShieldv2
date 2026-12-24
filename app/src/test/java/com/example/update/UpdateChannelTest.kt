package com.example.update

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import com.example.ui.screens.appUpdateStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Numbered releases and test builds (the owner's decision, December 2026): where each is read,
 * which one a phone starts on, "nothing released yet" as no update, and never an older build.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateChannelTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs get() = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)

    @Before
    fun clean() {
        prefs.edit().clear().commit()
    }

    @After
    fun stop() {
        scope.coroutineContext[Job]?.cancel()
    }

    private val apkBytes = ByteArray(5000) { (it % 251).toByte() }
    private fun versionJson(code: Int) = """{"versionCode":$code,"commit":"170f2ff","builtAt":"2026-12-23T03:21:22Z",""" +
        """"notes":"Build $code","size":${apkBytes.size},"sha256":"${AppSigning.sha256Hex(apkBytes)}"}"""

    /** Answers by address; anything else is a 404. Records what was asked for. */
    private class FakeGitHub {
        val routes = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, ByteArray>>()
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        /** An address whose answer waits for this latch (a slow GitHub). */
        @Volatile var slow: Pair<String, CountDownLatch>? = null
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val url = chain.request().url.toString()
            asked += url
            slow?.let { (address, latch) -> if (address == url) latch.await(5, TimeUnit.SECONDS) }
            val (code, body) = routes[url] ?: (404 to "Not Found".toByteArray())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody()).build()
        }).build()
    }

    private fun updater(github: FakeGitHub, installedCode: Int, base: String = "", apkCheck: (java.io.File) -> Boolean = { true }) =
        AppUpdater(
            context, scope, github.client, installedCode = installedCode, installedName = "dev",
            official = true, apkIsOfficial = apkCheck, baseUrl = base
        )

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 3000
        while (!condition() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    private fun AppUpdater.checkAndWait() {
        check()
        waitUntil { !state.value.checking }
    }

    @Test
    fun `releases and test builds are read from their own addresses`() {
        val repo = "https://github.com/somak135/StreamShieldv2"
        assertEquals("$repo/releases/latest/download/version.json", UpdateRule.versionUrl(UpdateChannel.STABLE, ""))
        assertEquals("$repo/releases/latest/download/StreamShield.apk", UpdateRule.apkUrl(UpdateChannel.STABLE, ""))
        // The address phones on builds before channels read: unchanged, so they keep updating.
        assertEquals("$repo/releases/download/latest/version.json", UpdateRule.versionUrl(UpdateChannel.NIGHTLY, ""))
        assertEquals("$repo/releases/download/latest/StreamShield.apk", UpdateRule.apkUrl(UpdateChannel.NIGHTLY, ""))
        assertEquals(UpdateRule.VERSION_URL, UpdateRule.versionUrl(UpdateChannel.NIGHTLY, ""))
        assertEquals(UpdateRule.APK_URL, UpdateRule.apkUrl(UpdateChannel.NIGHTLY, ""))
        // A test build's stand-in for GitHub.
        val base = "http://10.0.2.2:8766"
        assertEquals("$base/stable/version.json", UpdateRule.versionUrl(UpdateChannel.STABLE, base))
        assertEquals("$base/stable/StreamShield.apk", UpdateRule.apkUrl(UpdateChannel.STABLE, base))
        assertEquals("$base/nightly/version.json", UpdateRule.versionUrl(UpdateChannel.NIGHTLY, base))
        assertEquals("$base/nightly/StreamShield.apk", UpdateRule.apkUrl(UpdateChannel.NIGHTLY, base))
    }

    @Test
    fun `the stand-in for GitHub is only for test builds and only an http address`() {
        assertEquals("http://10.0.2.2:8766", UpdateRule.testBaseUrl("http://10.0.2.2:8766/", testBuild = true))
        assertEquals("https://example.test", UpdateRule.testBaseUrl("  https://example.test ", testBuild = true))
        // A published build ignores it even if one was passed.
        assertEquals("", UpdateRule.testBaseUrl("http://10.0.2.2:8766", testBuild = false))
        assertEquals("", UpdateRule.testBaseUrl("", testBuild = true))
        assertEquals("", UpdateRule.testBaseUrl("file:///sdcard/site", testBuild = true))
        // This build (unit tests run the debug build) uses what it was built with: normally nothing.
        assertEquals(UpdateRule.testBaseUrl(BuildConfig.UPDATE_BASE_URL, testBuild = true), UpdateRule.TEST_BASE_URL)
    }

    @Test
    fun `every phone takes releases until test builds are switched on`() {
        assertEquals(UpdateChannel.STABLE, UpdateRule.startChannel(null))
        // Once switched, the record decides.
        assertEquals(UpdateChannel.STABLE, UpdateRule.startChannel(UpdateChannel.STABLE))
        assertEquals(UpdateChannel.NIGHTLY, UpdateRule.startChannel(UpdateChannel.NIGHTLY))
        assertEquals(UpdateChannel.STABLE, UpdateChannel.of("stable"))
        assertEquals(UpdateChannel.NIGHTLY, UpdateChannel.of("nightly"))
        assertNull(UpdateChannel.of("beta"))
        assertNull(UpdateChannel.of(null))
    }

    @Test
    fun `a phone that took every push before channels takes releases too, and the switch is kept`() {
        val github = FakeGitHub()
        // A new install: releases.
        assertEquals(UpdateChannel.STABLE, updater(github, 905).state.value.channel)

        // An update from a build before channels that had looked for updates (it kept the
        // "latest" pre-release's version.json under "latest"): releases as well (test builds are
        // opt-in, the owner's decision), and nothing older is offered from what it kept.
        prefs.edit().clear().putString("latest", versionJson(46)).putLong("last_check_at", 1L)
            .putInt("dismissed_code", 46).commit()
        val old = updater(github, 46)
        assertEquals(UpdateChannel.STABLE, old.state.value.channel)
        assertNull(old.state.value.latest)
        assertFalse(old.state.value.available)

        // Test builds on: kept for later starts, with what the earlier build had seen.
        old.setChannel(nightly = true)
        assertEquals("nightly", prefs.getString("channel", null))
        updater(github, 46).state.value.let { s ->
            assertEquals(UpdateChannel.NIGHTLY, s.channel)
            assertEquals(46, s.latest?.versionCode)
            assertEquals(46, s.dismissedCode)
        }
        // Off again: kept as well.
        updater(github, 46).setChannel(nightly = false)
        assertEquals(UpdateChannel.STABLE, updater(github, 46).state.value.channel)
    }

    @Test
    fun `Later is kept per channel`() {
        val github = FakeGitHub().apply {
            routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(920).toByteArray()
            routes[UpdateRule.VERSION_URL] = 200 to versionJson(925).toByteArray()
        }
        val updater = updater(github, 915)
        updater.setChannel(nightly = true)
        waitUntil { !updater.state.value.checking && updater.state.value.latest != null }
        assertTrue(updater.state.value.showCard)
        // "Later" on test build 925, then releases: release 920 is newer than 915, and its card shows.
        updater.later()
        assertFalse(updater.state.value.showCard)
        updater.setChannel(nightly = false)
        waitUntil { !updater.state.value.checking && updater.state.value.latest?.versionCode == 920 }
        updater.state.value.let { s ->
            assertEquals(0, s.dismissedCode)
            assertTrue(s.available && s.showCard)
        }
        // Back on test builds, 925 stays set aside.
        updater.setChannel(nightly = true)
        waitUntil { !updater.state.value.checking }
        assertEquals(925, updater.state.value.dismissedCode)
        assertFalse(updater.state.value.showCard)
    }

    @Test
    fun `a download from the channel left is not installed, and the chosen one is looked at`() {
        val base = "http://10.0.2.2:8766"
        val latch = CountDownLatch(1)
        val github = FakeGitHub().apply {
            routes["$base/stable/version.json"] = 200 to versionJson(910).toByteArray()
            routes["$base/nightly/version.json"] = 200 to versionJson(920).toByteArray()
            routes["$base/nightly/StreamShield.apk"] = 200 to apkBytes
            // The test build's APK is slow to come.
            slow = "$base/nightly/StreamShield.apk" to latch
        }
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        val updater = updater(github, 905, base = base)
        updater.setChannel(nightly = true)
        waitUntil { !updater.state.value.checking && updater.state.value.latest?.versionCode == 920 }
        updater.update()
        waitUntil { "$base/nightly/StreamShield.apk" in github.asked }
        assertTrue(updater.state.value.busy)
        // Test builds off while it downloads.
        github.asked.clear()
        updater.setChannel(nightly = false)
        latch.countDown()
        waitUntil { "$base/stable/version.json" in github.asked && !updater.state.value.checking && !updater.state.value.busy }
        updater.state.value.let { s ->
            assertFalse(s.busy || s.installing)
            assertEquals("", s.error)
            assertEquals(UpdateChannel.STABLE, s.channel)
            assertEquals(910, s.latest?.versionCode)
        }
        // Never handed to Android, and nothing left in the cache.
        assertTrue(context.packageManager.packageInstaller.allSessions.isEmpty())
        assertTrue(java.io.File(context.cacheDir, "update").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `before the first version tag, releases are no update and no failure`() {
        assertTrue(UpdateRule.nothingPublished(UpdateChannel.STABLE, 404, ""))
        assertTrue(UpdateRule.nothingPublished(UpdateChannel.STABLE, 200, "  \n"))
        assertFalse(UpdateRule.nothingPublished(UpdateChannel.STABLE, 200, versionJson(910)))
        assertFalse(UpdateRule.nothingPublished(UpdateChannel.STABLE, 500, ""))
        // The "latest" pre-release always exists but for the seconds it is replaced: a failure.
        assertFalse(UpdateRule.nothingPublished(UpdateChannel.NIGHTLY, 404, ""))

        val github = FakeGitHub()
        val updater = updater(github, 905)
        updater.checkAndWait()
        updater.state.value.let { s ->
            assertTrue(UpdateRule.STABLE_VERSION_URL in github.asked)
            assertFalse(UpdateRule.VERSION_URL in github.asked)
            assertFalse(s.checkFailed)
            assertTrue(s.nothingReleased)
            assertNull(s.latest)
            assertTrue(s.lastCheckAt > 0L)
            assertFalse(s.available || s.showCard)
            assertTrue(appUpdateStatus(s), appUpdateStatus(s).startsWith("No release yet · checked "))
        }
        // Remembered for the next start.
        assertTrue(updater(github, 905).state.value.nothingReleased)

        // A release with an empty version file: the same.
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to ByteArray(0)
        updater.checkAndWait()
        assertFalse(updater.state.value.checkFailed)
        assertTrue(updater.state.value.nothingReleased)
        // GitHub failing is a failure, tried again later.
        github.routes[UpdateRule.STABLE_VERSION_URL] = 503 to "busy".toByteArray()
        updater.checkAndWait()
        assertTrue(updater.state.value.checkFailed)
        // The first release.
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(910).toByteArray()
        updater.checkAndWait()
        updater.state.value.let { s ->
            assertFalse(s.checkFailed || s.nothingReleased)
            assertEquals(910, s.latest?.versionCode)
            assertTrue(s.available && s.showCard)
            assertEquals("Version 910 is available", appUpdateStatus(s))
        }
    }

    @Test
    fun `switching looks at once, and a test build is never replaced by an older release`() {
        val github = FakeGitHub().apply {
            routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(910).toByteArray()
            routes[UpdateRule.VERSION_URL] = 200 to versionJson(920).toByteArray()
        }
        val before = updater(github, 905)
        before.checkAndWait()
        assertEquals(910, before.state.value.latest?.versionCode)
        // Test builds on: the newest push is looked for and offered at once.
        before.setChannel(nightly = true)
        waitUntil { !before.state.value.checking }
        assertTrue(UpdateRule.VERSION_URL in github.asked)
        before.state.value.let { s ->
            assertEquals(UpdateChannel.NIGHTLY, s.channel)
            assertEquals(920, s.latest?.versionCode)
            assertTrue(s.available)
        }

        // Test build 920 installed; then back to releases, whose newest is 910.
        val after = updater(github, 920)
        assertEquals(UpdateChannel.NIGHTLY, after.state.value.channel)
        assertFalse(after.state.value.available)
        github.asked.clear()
        after.setChannel(nightly = false)
        // What is known of releases shows at once (910, older): nothing offered.
        assertEquals(910, after.state.value.latest?.versionCode)
        assertFalse(after.state.value.available)
        waitUntil { !after.state.value.checking }
        assertTrue(UpdateRule.STABLE_VERSION_URL in github.asked)
        after.state.value.let { s ->
            assertTrue(s.aheadOfRelease)
            assertFalse(s.available || s.showCard)
            assertEquals("Newer than the latest release", appUpdateStatus(s))
        }
        // The next release is offered.
        github.routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(930).toByteArray()
        after.checkAndWait()
        after.state.value.let { s ->
            assertFalse(s.aheadOfRelease)
            assertTrue(s.available)
            assertEquals("Version 930 is available", appUpdateStatus(s))
        }
        // Setting the channel it already has looks at nothing.
        github.asked.clear()
        after.setChannel(nightly = false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(github.asked.isEmpty())
    }

    @Test
    fun `a switch during a check looks at the new channel once the check is over`() {
        val latch = CountDownLatch(1)
        val github = FakeGitHub().apply {
            routes[UpdateRule.STABLE_VERSION_URL] = 200 to versionJson(910).toByteArray()
            routes[UpdateRule.VERSION_URL] = 200 to versionJson(920).toByteArray()
            slow = UpdateRule.STABLE_VERSION_URL to latch
        }
        val updater = updater(github, 905)
        updater.check()
        waitUntil { UpdateRule.STABLE_VERSION_URL in github.asked }
        assertTrue(updater.state.value.checking)
        updater.setChannel(nightly = true)
        latch.countDown()
        waitUntil { UpdateRule.VERSION_URL in github.asked && !updater.state.value.checking }
        updater.state.value.let { s ->
            // The release found meanwhile was not shown as test builds' newest.
            assertEquals(UpdateChannel.NIGHTLY, s.channel)
            assertEquals(920, s.latest?.versionCode)
            assertFalse(s.checkFailed)
        }
        // ...but kept for releases.
        updater.setChannel(nightly = false)
        assertEquals(910, updater.state.value.latest?.versionCode)
    }

    @Test
    fun `a test build's stand-in for GitHub serves both channels, the APK included`() {
        val base = "http://10.0.2.2:8766"
        val github = FakeGitHub().apply {
            routes["$base/stable/version.json"] = 200 to versionJson(910).toByteArray()
            routes["$base/nightly/version.json"] = 200 to versionJson(920).toByteArray()
            routes["$base/nightly/StreamShield.apk"] = 200 to apkBytes
        }
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        val updater = updater(github, 905, base = base)
        updater.checkAndWait()
        assertEquals(910, updater.state.value.latest?.versionCode)
        updater.setChannel(nightly = true)
        waitUntil { !updater.state.value.checking }
        assertEquals(920, updater.state.value.latest?.versionCode)
        updater.update()
        waitUntil { context.packageManager.packageInstaller.allSessions.isNotEmpty() || updater.state.value.error.isNotEmpty() }
        assertEquals("", updater.state.value.error)
        assertTrue("$base/nightly/StreamShield.apk" in github.asked)
        // GitHub itself is never asked.
        assertFalse(github.asked.any { it.startsWith(UpdateRule.REPO) })
    }

    @Test
    fun `a release's version file reads like a test build's, and both names title Settings`() {
        val release = UpdateRule.parse(versionJson(910))!!
        assertEquals(910, release.versionCode)
        assertEquals("Build 910", release.notes)
        assertEquals("Version 910 · 1.2.0 (abcdef1)", UpdateRule.versionTitle(910, "1.2.0", "abcdef1234567"))
        assertEquals("Version 920 · dev-abcdef1", UpdateRule.versionTitle(920, "dev-abcdef1", "abcdef1234567"))
    }

    @Test
    fun `test builds are off until switched on, a choice made stays, and it survives a backup`() = runBlocking {
        assertFalse(ShieldPreferencesState().nightlyUpdates)
        val repo = UserPreferencesRepository(context)
        repo.setNightlyUpdates(true)
        assertTrue(repo.preferencesFlow.first().nightlyUpdates)
        val backup = repo.toBackupJson(repo.preferencesFlow.first())
        assertTrue(backup.getBoolean("nightlyUpdates"))
        repo.setNightlyUpdates(false)
        repo.restoreFromBackup(backup)
        assertTrue(repo.preferencesFlow.first().nightlyUpdates)
        // A backup from before channels leaves it alone.
        repo.restoreFromBackup(JSONObject().put("updateChecks", true))
        assertTrue(repo.preferencesFlow.first().nightlyUpdates)
        repo.setNightlyUpdates(false)
    }
}
