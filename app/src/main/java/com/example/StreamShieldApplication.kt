package com.example

import android.app.Application
import android.content.Context
import com.example.data.ListenBrainzCleanup
import com.example.data.UploadAlertWorker
import com.example.diagnostics.CrashReports
import com.example.recap.RecapTestSeed

/**
 * The app's process: sets up only what must be in place before anything else runs, so starting
 * stays as cheap as it was. Here that is the local crash reports' handler (diagnostics/
 * CrashReports.kt), first, so a crash in an activity, a worker or a receiver leaves a report.
 */
class StreamShieldApplication : Application() {
    /**
     * Not in onCreate: Android starts the content providers (androidx.startup's, which starts
     * WorkManager) between attachBaseContext and onCreate, and a crash there left no report.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        CrashReports.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        // Diagnostics' "Data this session" counts from here.
        com.example.diagnostics.DataUsage.start()
        // What ListenBrainz (test build 51, removed again) left: four file checks when nothing is there.
        ListenBrainzCleanup.run(this)
        // Test builds only (debug, or -PwebviewDebug=true): one upload alert check on request
        // over adb, and YouTube's feeds "down" on request, for as long as the process lives
        // (UploadAlertWorker.TEST_ACTION, FeedTestSwitch), the Music Recap's test plays
        // (RecapTestSeed) and the native video experiment's quality sweep and forced fallback
        // (NativeSweep, NativeTestFallback).
        if (BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG) {
            UploadAlertWorker.registerTestTrigger(this)
            RecapTestSeed.register(this)
            // The native video experiment's quality sweep (com.example.nativeplayer.TEST_SWEEP).
            com.example.nativeplayer.NativeSweep.register(this)
            // ... and its forced fallback (com.example.nativeplayer.TEST_FALLBACK).
            com.example.nativeplayer.NativeTestFallback.register(this)
        }
    }
}
