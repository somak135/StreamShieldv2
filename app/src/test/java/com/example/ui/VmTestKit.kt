package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.robolectric.Shadows.shadowOf

/**
 * Shared scaffold of the ViewModel tests and the controller tests' `browser/ControllerHarness`
 * (Robolectric): [settle] and [TestViewModels]. The
 * process-wide singletons are made fresh for every test by `testing/FreshAppSingletons`.
 */

/** Runs the main looper (and waits for the IO threads) until [done] or [maxMs]. */
internal fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
    val until = System.currentTimeMillis() + maxMs
    while (System.currentTimeMillis() < until) {
        shadowOf(Looper.getMainLooper()).idle()
        if (done()) return
        Thread.sleep(10)
    }
}

/** Makes ViewModels as the activity gets them, each in its own store; [clear] them in the test's tearDown. */
internal class TestViewModels {
    private val stores = ArrayList<ViewModelStore>()

    /** Not `AndroidViewModelFactory.getInstance(app)`: that keeps the first test's Application (AGENTS.md). */
    fun make(app: Application): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
    }

    /** Clears every ViewModel made here, which ends their work. */
    fun clear() {
        stores.forEach { it.clear() }
        stores.clear()
    }
}
