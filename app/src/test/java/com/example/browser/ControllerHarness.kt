package com.example.browser

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.ui.AppTab
import com.example.ui.StreamShieldViewModel
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/** Runs the main looper (and waits for the IO threads) until [done] or [maxMs]. */
internal fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
    val until = System.currentTimeMillis() + maxMs
    while (System.currentTimeMillis() < until) {
        shadowOf(Looper.getMainLooper()).idle()
        if (done()) return
        Thread.sleep(10)
    }
}

/**
 * The ViewModels and [BrowserController] the controller tests build under Robolectric, and their
 * teardown ([setUp] / [tearDown] from the test's own `@Before` / `@After`). The app's singletons
 * are made fresh for every test by FreshAppSingletons.
 */
internal class ControllerHarness {
    val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private var activity: ActivityController<ComponentActivity>? = null

    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    fun tearDown() {
        activity?.pause()?.stop()?.destroy()
        stores.forEach { it.clear() }
    }

    fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
    }

    /** A [BrowserController] for [vm] in a fresh activity. */
    fun newController(vm: StreamShieldViewModel): BrowserController {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        return BrowserController(activity!!.get(), vm)
    }

    /** A ViewModel with its stored settings read, on the You tab, and its [BrowserController]. */
    fun newViewModelAndController(): Pair<StreamShieldViewModel, BrowserController> {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        // Not Home: coming back to it would refresh For you (requests to YouTube).
        vm.selectTab(AppTab.LIBRARY)
        val controller = newController(vm)
        settle(maxMs = 200)
        return vm to controller
    }
}
