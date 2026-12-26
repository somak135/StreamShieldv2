package com.example.testing

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.UserPreferencesRepository
import com.example.ui.StreamShieldViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The hang of full unit-test runs (December 2026; see [FreshAppSingletons]). A ViewModel's start
 * writes a preference from the main thread (`dropRemovedSettings`), and DataStore runs that
 * edit's transform in the caller's context, so the write needs one more main-looper task. The
 * first test ends before that task runs (as a quick test on a busy PC did), Robolectric empties
 * the main looper, and the task is lost with DataStore's write lock held. The second test, in the
 * same sandbox, must still write a preference (it waited forever before the fix).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PendingPrefsWriteTest {

    @get:Rule val hangGuard = HangGuard(60_000)

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `a ends with a write waiting for the main looper`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        runBlocking(Dispatchers.IO) { UserPreferencesRepository(app).setContinueOffers(true) }
        val store = ViewModelStore()
        ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        // DataStore's writer posts the transform to the main looper meanwhile; nothing runs it.
        Thread.sleep(500)
        store.clear()
    }

    @Test
    fun `b next test still writes`() {
        runBlocking(Dispatchers.IO) {
            withTimeout(10_000) { UserPreferencesRepository(app).setContinueOffers(false) }
        }
    }
}
