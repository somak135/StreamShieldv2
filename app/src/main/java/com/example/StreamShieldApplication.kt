package com.example

import android.app.Application
import android.content.Context
import com.example.diagnostics.CrashReports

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
}
