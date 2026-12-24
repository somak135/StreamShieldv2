package com.example

import android.app.Application
import com.example.diagnostics.CrashReports

/**
 * The app's process: sets up only what must be in place before anything else runs, so starting
 * stays as cheap as it was. Here that is the local crash reports' handler (diagnostics/
 * CrashReports.kt), first, so a crash in an activity, a worker or a receiver leaves a report.
 */
class StreamShieldApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReports.install(this)
    }
}
