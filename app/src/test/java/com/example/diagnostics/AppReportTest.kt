package com.example.diagnostics

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.example.data.ShieldPreferencesState
import com.example.data.ThemeMode
import com.example.update.UpdateRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import org.robolectric.shadows.ShadowWebView

/** The build's commit, the Diagnostics header and Settings → App's version title. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppReportTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the build knows its commit, or says it does not`() {
        val commit = BuildConfig.GIT_COMMIT
        assertTrue(commit, commit == "unknown" || commit.matches(Regex("[0-9a-f]{12}")))
    }

    @Test
    fun `Settings shows the version name with the commit next to the version code`() {
        // GitHub's builds are named after their commit already.
        assertEquals("Version 46 · dev-78892a3", UpdateRule.versionTitle(46, "dev-78892a3", "78892a3c1d2e"))
        // A tag build, and a PC build: the commit is added.
        assertEquals("Version 50 · 1.2.0 (78892a3)", UpdateRule.versionTitle(50, "1.2.0", "78892a3c1d2e"))
        assertEquals("Version 1 · 1.0 (78892a3)", UpdateRule.versionTitle(1, "1.0", "78892A3C1D2E"))
        // AI Studio (no git) and tests without a name.
        assertEquals("Version 1 · 1.0", UpdateRule.versionTitle(1, "1.0", "unknown"))
        assertEquals("Version 40", UpdateRule.versionTitle(40, "", ""))
        assertEquals("Version 40 · 78892a3", UpdateRule.versionTitle(40, "", "78892a3c1d2e"))
    }

    @Test
    fun `the phone is named once`() {
        assertEquals("Google Pixel 9 Pro", AppReport.phoneName("Google", "Pixel 9 Pro"))
        assertEquals("samsung SM-S918B", AppReport.phoneName("samsung", "samsung SM-S918B"))
        assertEquals("Xiaomi 2201116SG", AppReport.phoneName("xiaomi", "2201116SG"))
        assertEquals("unknown", AppReport.phoneName("", ""))
    }

    @Test
    fun `the header says which build, phone, Android, WebView, installer and key`() {
        shadowOf(context.packageManager).setInstallSourceInfo(context.packageName, "com.android.vending", "com.android.vending")
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply {
            packageName = "com.google.android.webview"
            versionName = "143.0.7499.34"
        })
        // Robolectric's copy carries no certificate: Android can't say ("unknown").
        assertEquals(null, AppReport.collect(context).officialKey)
        assertTrue(AppReport.header(AppReport.collect(context), null).contains("Signed with StreamShield's key: unknown"))
        // Signed with some other key.
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).signingInfo =
            Shadow.newInstanceOf(SigningInfo::class.java).also {
                Shadow.extract<ShadowSigningInfo>(it).setSignatures(arrayOf(Signature("another key".toByteArray())))
            }
        val info = AppReport.collect(context)
        assertEquals("com.google.android.webview 143.0.7499.34", info.webView)
        assertEquals("com.android.vending", info.installer)
        assertEquals(false, info.officialKey)
        val header = AppReport.header(info, "ad blocking on")
        assertTrue(header, header.startsWith("StreamShield ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), commit ${BuildConfig.GIT_COMMIT}"))
        listOf(
            "Phone: ",
            ", Android ${android.os.Build.VERSION.RELEASE} (API 35)",
            "WebView: com.google.android.webview 143.0.7499.34",
            "Installed by: com.android.vending",
            "Signed with StreamShield's key: no",
            "Settings: ad blocking on"
        ).forEach { assertTrue("missing: $it\n$header", header.contains(it)) }
        // Installed by the app itself, or from a computer.
        shadowOf(context.packageManager).setInstallSourceInfo(context.packageName, context.packageName, context.packageName)
        assertEquals("StreamShield (its own update)", AppReport.collect(context).installer)
    }

    @Test
    fun `the settings line names the settings that explain problems, never the post box`() {
        val p = ShieldPreferencesState(
            adBlockEnabled = true,
            sponsorSkipEnabled = false,
            backgroundPlayEnabled = true,
            autoPipOnLeave = false,
            autoplayEnabled = true,
            playbackSpeed = 1.25f,
            rememberSpeedAcrossVideos = false,
            themeMode = ThemeMode.DARK,
            syncServerUrl = "https://ss-1a2b3c4d.workers.dev",
            askEnabled = true,
            returnDislikeEnabled = true,
            qualityMobile = com.example.data.VideoQuality.P480
        )
        val line = AppReport.settingsLine(p, syncOn = true)
        assertEquals(
            "ad blocking on · SponsorBlock off · dislike counts on · background play on · auto PiP off · autoplay on · " +
                "speed 1.25x reset each video · quality Wi-Fi auto, mobile data 480p · theme dark · sync on",
            line
        )
        val header = AppReport.diagnosticsHeader(AppReport.info(context), line)
        assertFalse(header.contains("workers.dev"))
        assertTrue(header.lines().last().matches(Regex("Copied: \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")))
    }

    @Test
    fun `the header names the builds the phone takes`() {
        assertEquals("releases", AppReport.updatesLine(ShieldPreferencesState()))
        assertEquals("test builds (every change)", AppReport.updatesLine(ShieldPreferencesState(nightlyUpdates = true)))
        assertEquals("releases, daily check off", AppReport.updatesLine(ShieldPreferencesState(updateChecks = false)))
        val p = ShieldPreferencesState(nightlyUpdates = true)
        val header = AppReport.diagnosticsHeader(AppReport.info(context), AppReport.settingsLine(p, syncOn = false), AppReport.updatesLine(p))
        assertTrue(header, header.contains("\nUpdates: test builds (every change)\nSettings: ad blocking on"))
        // A crash report written before the ViewModel had a value: no line rather than a guess.
        assertFalse(AppReport.header(AppReport.info(context), null, null).contains("Updates:"))
    }

    @Test
    fun `ListenBrainz is named when on, its token never`() {
        val token = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
        com.example.scrobble.ListenBrainzStore(context).save(token, "tester")
        val p = ShieldPreferencesState(listenBrainzEnabled = true, listenBrainzNowPlaying = true)
        val line = AppReport.settingsLine(p, syncOn = false)
        assertTrue(line, line.endsWith(" · sync off · ListenBrainz on"))
        assertFalse(AppReport.settingsLine(ShieldPreferencesState(), syncOn = false).contains("ListenBrainz"))
        val header = AppReport.diagnosticsHeader(AppReport.info(context), line, AppReport.updatesLine(p))
        assertFalse(header, header.contains(token) || header.contains("tester"))
        val report = CrashReports.reportText(header, "main", RuntimeException("refused Token $token"), 0L)
        assertFalse(report, report.contains(token))
    }
}
