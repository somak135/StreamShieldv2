package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.testing.HangGuard
import com.example.ui.screens.SettingsPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Links into Settings through the ViewModel: a link (the Ask sheet's key link, the Downloads
 * gear) opens its page, and the You tab's gear afterwards opens the top list, not the page an
 * earlier link left behind. MainActivity passes `settingsPage` to SettingsScreen as its start page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsLinkVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        viewModels.clear()
    }

    private fun newViewModel(): StreamShieldViewModel {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        return vm
    }

    @Test
    fun `links open their page, the gear the top list`() {
        val vm = newViewModel()
        assertFalse(vm.showSettings.value)
        assertNull(vm.settingsPage.value)

        // The Ask sheet's key link.
        vm.openSettings(SettingsPage.ASK)
        assertTrue(vm.showSettings.value)
        assertEquals(SettingsPage.ASK, vm.settingsPage.value)
        vm.closeSettings()
        assertFalse(vm.showSettings.value)

        // The You tab's gear: the top list, not the Ask page left from before.
        vm.openSettings()
        assertTrue(vm.showSettings.value)
        assertNull(vm.settingsPage.value)
        vm.closeSettings()

        // The Downloads gear.
        vm.openSettings(SettingsPage.MUSIC_DOWNLOADS)
        assertEquals(SettingsPage.MUSIC_DOWNLOADS, vm.settingsPage.value)
        vm.closeSettings()
        vm.openSettings()
        assertNull(vm.settingsPage.value)
    }
}
