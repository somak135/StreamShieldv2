package com.example.browser

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.ui.AppTab
import com.example.ui.StreamShieldViewModel
import com.example.ui.TestViewModels
import com.example.ui.settle
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController

/**
 * The ViewModels and [BrowserController] the controller tests build under Robolectric, and their
 * teardown ([setUp] / [tearDown] from the test's own `@Before` / `@After`). The app's singletons
 * are made fresh for every test by FreshAppSingletons; [settle] is the ViewModel tests' own
 * (ui/VmTestKit.kt).
 */
internal class ControllerHarness {
    val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()
    private var activity: ActivityController<ComponentActivity>? = null

    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    fun tearDown() {
        activity?.pause()?.stop()?.destroy()
        viewModels.clear()
    }

    fun newViewModel(): StreamShieldViewModel = viewModels.make(app)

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
