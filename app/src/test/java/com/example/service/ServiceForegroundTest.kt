package com.example.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The playback service and Android's foreground (found 27 Dec 2026 on Android 17): once out of the
 * foreground while the app is hidden it cannot return, and Android 17 then mutes the app and cuts
 * its network. So a pause leaves the foreground only after it lasted
 * [BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS], and a service already out of it does not
 * ask again at every paused update (Android only refuses it from the background).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServiceForegroundTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = SongCover.resetForTest()

    @After
    fun tearDown() = SongCover.resetForTest()

    private fun update(playing: Boolean, title: String = "A song"): Intent =
        Intent(app, BackgroundPlaybackService::class.java)
            .setAction(BackgroundPlaybackService.ACTION_UPDATE)
            .putExtra(BackgroundPlaybackService.EXTRA_TITLE, title)
            .putExtra(BackgroundPlaybackService.EXTRA_PLAYING, playing)

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test
    fun `a moment paused keeps the foreground, a pause that lasts leaves it`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = true), 0, 1)
            pass(10)
            assertFalse(shadowOf(service).isForegroundStopped)
            // A seek's moment, or the switch between the page and the app's player.
            service.onStartCommand(update(playing = false), 0, 2)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS / 2)
            assertFalse(shadowOf(service).isForegroundStopped)
            service.onStartCommand(update(playing = true), 0, 3)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS * 2)
            assertFalse(shadowOf(service).isForegroundStopped)
            // Paused for good: out of the foreground (the controls stay).
            service.onStartCommand(update(playing = false), 0, 4)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
            assertTrue(shadowOf(service).isForegroundStopped)
            assertFalse(shadowOf(service).notificationShouldRemoved)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `out of the foreground, paused updates do not ask for it again`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = true), 0, 1)
            service.onStartCommand(update(playing = false), 0, 2)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
            assertTrue(shadowOf(service).isForegroundStopped)
            val shown = shadowOf(service).lastForegroundNotification
            // Another paused update (a new title): no startForeground() (refused from the background
            // with a "Disallowed" line each time), only the notification changes.
            service.onStartCommand(update(playing = false, title = "Another song"), 0, 3)
            pass(10)
            assertSame(shown, shadowOf(service).lastForegroundNotification)
            assertTrue(shadowOf(service).isForegroundStopped)
            // Playing again (allowed where Android allows it, e.g. the app in front): foreground.
            service.onStartCommand(update(playing = true, title = "Another song"), 0, 4)
            pass(10)
            assertFalse(shadowOf(service).isForegroundStopped)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `later paused updates do not put off leaving the foreground`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = true), 0, 1)
            service.onStartCommand(update(playing = false), 0, 2)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS - 1_000)
            // The page loading the next song, paused: a new title, still paused.
            service.onStartCommand(update(playing = false, title = "Next song"), 0, 3)
            pass(1_100)
            assertTrue(shadowOf(service).isForegroundStopped)
            assertFalse(shadowOf(service).notificationShouldRemoved)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `started with startService while paused, it does not ask for the foreground`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = false), 0, 1)
            pass(10)
            // From the background Android only refuses it; nothing is owed.
            assertEquals(0, shadowOf(service).lastForegroundNotificationId)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `a shutdown right after startForegroundService still calls startForeground`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            val started = update(playing = true).putExtra(BackgroundPlaybackService.EXTRA_FOREGROUND, true)
            // Owed from the start command; the shutdown arrives before the service drew anything.
            service.onStartCommand(Intent(app, BackgroundPlaybackService::class.java)
                .setAction("com.example.action.BG_SHUTDOWN").putExtra(BackgroundPlaybackService.EXTRA_FOREGROUND, true), 0, 1)
            // (The removal clears Robolectric's notification; its id stays.)
            assertEquals(BackgroundPlaybackService.NOTIFICATION_ID, shadowOf(service).lastForegroundNotificationId)
            assertTrue(shadowOf(service).notificationShouldRemoved)
            assertTrue(shadowOf(service).isStoppedBySelf)
            // A pause's pending leave does not outlive a shutdown.
            val again = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
            try {
                val s2 = again.get()
                s2.onStartCommand(started, 0, 1)
                s2.onStartCommand(update(playing = false), 0, 2)
                s2.onStartCommand(Intent(app, BackgroundPlaybackService::class.java).setAction("com.example.action.BG_SHUTDOWN"), 0, 3)
                assertTrue(shadowOf(s2).notificationShouldRemoved)
                pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
                assertTrue(shadowOf(s2).notificationShouldRemoved)
            } finally {
                again.destroy()
            }
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `a shutdown out of the foreground still calls startForeground`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = true), 0, 1)
            service.onStartCommand(update(playing = false), 0, 2)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
            assertTrue(shadowOf(service).isForegroundStopped)
            // Robolectric keeps the last startForeground()'s id through stopForeground(): cleared
            // here, it shows whether the shutdown calls it again.
            org.robolectric.shadows.ShadowService::class.java.getDeclaredField("lastForegroundNotificationId")
                .apply { isAccessible = true }.setInt(shadowOf(service), 0)
            // The app sends the shutdown, then (before it is delivered) an update with
            // startForegroundService(): that start is owed already, though the service has not
            // seen it. Stopping without startForeground() would make Android crash the app.
            service.onStartCommand(Intent(app, BackgroundPlaybackService::class.java).setAction("com.example.action.BG_SHUTDOWN"), 0, 3)
            assertEquals(BackgroundPlaybackService.NOTIFICATION_ID, shadowOf(service).lastForegroundNotificationId)
            assertTrue(shadowOf(service).notificationShouldRemoved)
            assertTrue(shadowOf(service).isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `started with startForegroundService, a pause still calls startForeground once`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = true), 0, 1)
            service.onStartCommand(update(playing = false), 0, 2)
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
            val before = shadowOf(service).lastForegroundNotification
            // The control (the widget) started it again as a foreground service: owed.
            val restart = update(playing = false).putExtra(BackgroundPlaybackService.EXTRA_FOREGROUND, true)
            service.onStartCommand(restart, 0, 3)
            pass(10)
            val paid = shadowOf(service).lastForegroundNotification
            assertFalse(before === paid)
            // Once: later paused updates (each draws a new notification) do not call it again,
            // nor does another control while the service is in the foreground (nothing owed).
            service.onStartCommand(update(playing = false, title = "Another song"), 0, 4)
            pass(10)
            service.onStartCommand(update(playing = false, title = "A third song")
                .putExtra(BackgroundPlaybackService.EXTRA_FOREGROUND, true), 0, 5)
            pass(10)
            assertSame(paid, shadowOf(service).lastForegroundNotification)
            // Still paused: it leaves the foreground again after the grace, and asks no more.
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
            assertTrue(shadowOf(service).isForegroundStopped)
            service.onStartCommand(update(playing = false, title = "A fourth song"), 0, 6)
            pass(10)
            assertSame(paid, shadowOf(service).lastForegroundNotification)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `leaving the foreground shows the paused notification again`() {
        val controller = Robolectric.buildService(BackgroundPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(update(playing = true), 0, 1)
            service.onStartCommand(update(playing = false, title = "Paused song"), 0, 2)
            val manager = service.getSystemService(NotificationManager::class.java)
            // Whatever the system did with the foreground one (here: gone).
            manager.cancel(BackgroundPlaybackService.NOTIFICATION_ID)
            assertNull(shadowOf(manager).getNotification(BackgroundPlaybackService.NOTIFICATION_ID))
            pass(BackgroundPlaybackService.LEAVE_FOREGROUND_AFTER_MS + 100)
            assertTrue(shadowOf(service).isForegroundStopped)
            // Posted again: the service's last (paused) notification, so the controls stay.
            val last = BackgroundPlaybackService::class.java.getDeclaredField("lastNotification")
                .apply { isAccessible = true }.get(service) as Notification
            assertSame(last, shadowOf(manager).getNotification(BackgroundPlaybackService.NOTIFICATION_ID))
        } finally {
            controller.destroy()
        }
    }
}
