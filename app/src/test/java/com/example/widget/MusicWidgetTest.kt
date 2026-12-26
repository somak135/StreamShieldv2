package com.example.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.R
import com.example.service.BackgroundPlaybackService
import com.example.service.CoverRule
import com.example.service.PlaybackCommands
import com.example.service.SongCover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The home-screen music widget: its stored state, how it looks (live, paused, after the app was
 * swiped away, before any song), the RemoteViews it is drawn with, and its buttons, including
 * Play after the process has died.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class MusicWidgetTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = app

    private val song = MusicWidgetState(videoId = "abcdefghijk", title = "One More Time", artist = "Daft Punk")

    @Before
    fun setUp() {
        MusicWidgetArt.resetForTest()
        BackgroundPlaybackService.isRunning = false
    }

    @After
    fun tearDown() {
        BackgroundPlaybackService.isRunning = false
    }

    @Test
    fun `the state is kept and read back`() {
        val store = MusicWidgetStore(context)
        assertEquals(MusicWidgetState(), store.read())
        val state = song.copy(offlineId = "item-1", playing = true, live = true, updatedAt = 1234L, pid = 42)
        store.write(state)
        assertEquals(state, MusicWidgetStore(context).read())
        assertEquals("music_widget", MusicWidgetStore.FILE)
    }

    @Test
    fun `a state left by a process that died never shows as playing`() {
        val now = 2_000_000L
        val mine = song.copy(live = true, playing = true, updatedAt = now, pid = 7)
        assertTrue(MusicWidgetRule.aliveHere(mine, pid = 7, processStartedAt = now - 10))
        // Another process wrote it, or this one started after it was written.
        assertFalse(MusicWidgetRule.aliveHere(mine, pid = 8, processStartedAt = now - 10))
        assertFalse(MusicWidgetRule.aliveHere(mine, pid = 7, processStartedAt = now + 10))

        val live = MusicWidgetRule.look(mine, alive = true, serviceRunning = true)
        assertTrue(live.live && live.playing)
        assertEquals(MusicWidget.ACTION_PAUSE, MusicWidgetViews.playAction(live))
        assertEquals("One More Time", live.title)
        assertEquals("Daft Punk", live.subtitle)
        assertEquals("abcdefghijk", live.artKey)

        val paused = MusicWidgetRule.look(mine.copy(playing = false), alive = true, serviceRunning = true)
        assertTrue(paused.live && !paused.playing)
        assertEquals(MusicWidget.ACTION_PLAY, MusicWidgetViews.playAction(paused))

        // Dead process, or the service gone: the last song, Play opens the app and plays it.
        for (look in listOf(
            MusicWidgetRule.look(mine, alive = false, serviceRunning = true),
            MusicWidgetRule.look(mine, alive = true, serviceRunning = false),
            MusicWidgetRule.look(mine.copy(live = false), alive = true, serviceRunning = true)
        )) {
            assertFalse(look.live || look.playing)
            assertTrue(look.hasSong)
            assertEquals("One More Time", look.title)
            assertEquals(MusicWidget.ACTION_PLAY_LAST, MusicWidgetViews.playAction(look))
        }

        // Nothing played yet.
        val empty = MusicWidgetRule.look(MusicWidgetState(), alive = true, serviceRunning = true)
        assertEquals(MusicWidgetRule.EMPTY_TITLE, empty.title)
        assertEquals(MusicWidgetRule.EMPTY_SUBTITLE, empty.subtitle)
        assertEquals("", empty.artKey)
        assertEquals(MusicWidget.ACTION_SHOW, MusicWidgetViews.playAction(empty))
        assertEquals(context.getString(R.string.widget_empty_title), MusicWidgetRule.EMPTY_TITLE)
        assertEquals(context.getString(R.string.widget_empty_subtitle), MusicWidgetRule.EMPTY_SUBTITLE)
    }

    private fun applied(layout: Int, look: MusicWidgetRule.Look, art: Bitmap? = null): View =
        MusicWidgetViews.views(context, layout, look, art).apply(context, FrameLayout(context))

    @Test
    fun `strip and card show the song and dim previous and next without a player`() {
        val live = MusicWidgetRule.look(song.copy(live = true, playing = true), alive = true, serviceRunning = true)
        val idle = MusicWidgetRule.look(song.copy(live = true, playing = true), alive = false, serviceRunning = false)
        for (layout in listOf(R.layout.widget_music_strip, R.layout.widget_music_card)) {
            val view = applied(layout, live, Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
            assertEquals("One More Time", view.findViewById<TextView>(R.id.widget_title).text.toString())
            assertEquals("Daft Punk", view.findViewById<TextView>(R.id.widget_artist).text.toString())
            assertEquals("Pause", view.findViewById<ImageButton>(R.id.widget_play).contentDescription)
            for (id in listOf(R.id.widget_previous, R.id.widget_next)) {
                val button = view.findViewById<ImageButton>(id)
                assertTrue(button.isEnabled)
                assertEquals(255, button.imageAlpha)
            }

            val gone = applied(layout, idle)
            assertEquals("One More Time", gone.findViewById<TextView>(R.id.widget_title).text.toString())
            assertEquals("Play", gone.findViewById<ImageButton>(R.id.widget_play).contentDescription)
            for (id in listOf(R.id.widget_previous, R.id.widget_next)) {
                val button = gone.findViewById<ImageButton>(id)
                assertFalse(button.isEnabled)
                assertEquals(MusicWidgetViews.DIMMED_ALPHA, button.imageAlpha)
            }
        }
        // Android before 12: the card where it fits, upright and sideways; else the strip.
        assertEquals(R.layout.widget_music_card, MusicWidgetViews.build(context, live, null, heights(300, 160)).layoutId)
        assertEquals(R.layout.widget_music_strip, MusicWidgetViews.build(context, live, null, android.os.Bundle()).layoutId)
    }

    private fun heights(upright: Int, sideways: Int) = android.os.Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, upright)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, sideways)
    }

    @Test
    fun `the artist is shown without YouTube's Topic`() {
        assertEquals("Daft Punk", MusicWidgetRule.artistOf(" Daft Punk - Topic "))
        assertEquals("Daft Punk", MusicWidgetRule.artistOf("Daft Punk -Topic"))
        assertEquals("Topic Band", MusicWidgetRule.artistOf("Topic Band"))
        assertEquals("", MusicWidgetRule.artistOf(" - Topic"))
    }

    @Test
    fun `before Android 12 each way gets the layout that fits it`() {
        val strip = R.layout.widget_music_strip
        val card = R.layout.widget_music_card
        // (sideways, upright)
        assertEquals(strip to card, MusicWidgetViews.layoutsFor(heights(220, 116)))
        assertEquals(card to card, MusicWidgetViews.layoutsFor(heights(300, 160)))
        assertEquals(strip to strip, MusicWidgetViews.layoutsFor(heights(102, 51)))
        // Two short rows (the old 110 dp threshold drew a card with its buttons cut off).
        assertEquals(strip to strip, MusicWidgetViews.layoutsFor(heights(140, 110)))
        assertEquals(strip to strip, MusicWidgetViews.layoutsFor(null))
        // A card upright and a strip sideways: drawn upright here (the test's screen), as the card.
        val live = MusicWidgetRule.look(song.copy(live = true, playing = true), alive = true, serviceRunning = true)
        val both = MusicWidgetViews.build(context, live, null, heights(220, 116)).apply(context, FrameLayout(context))
        assertEquals(android.widget.LinearLayout.VERTICAL, (both as android.widget.LinearLayout).orientation)
        assertEquals("One More Time", both.findViewById<TextView>(R.id.widget_title).text.toString())
    }

    @Test
    fun `the widget shows the cover the lock screen loaded, without loading it again`() = runBlocking<Unit> {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidget(MusicWidgetProvider::class.java, R.layout.widget_music_strip)
        val art = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        SongCover.fetcher = { _, source -> asked += source; Bitmap.createBitmap(544, 544, Bitmap.Config.ARGB_8888) }
        BackgroundPlaybackService.isRunning = true
        MusicWidgetStore(context).write(song.copy(live = true, playing = true, updatedAt = System.currentTimeMillis(), pid = Process.myPid()))
        // Drawn before the cover is there: the widget asks for it (YouTube's thumbnail)...
        MusicWidget.refreshNow(context)
        // ...and the playback service for the page's artwork, which wins.
        SongCover.load(context, CoverRule.request("abcdefghijk", art, null))?.join()
        val until = System.currentTimeMillis() + 5_000
        while (SongCover.sessionBitmapFor("abcdefghijk")?.width != SongCover.SESSION_PX && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(SongCover.SESSION_PX, SongCover.sessionBitmapFor("abcdefghijk")!!.width)
        assertEquals(MusicWidgetArt.SIZE_PX, MusicWidgetArt.bitmapFor("abcdefghijk")!!.width)
        // Each source once; the widget asking again loads nothing.
        assertNull(MusicWidgetArt.load(context, "abcdefghijk"))
        assertTrue(asked.toList().toString(), asked.count { it == art } == 1 && asked.size <= 2)
        assertNotNull(shadowOf(manager).getViewFor(id))
    }

    @Test
    fun `a resize in a process without the cover loads it`() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidget(MusicWidgetProvider::class.java, R.layout.widget_music_strip)
        val cover = Bitmap.createBitmap(MusicWidgetArt.SIZE_PX, MusicWidgetArt.SIZE_PX, Bitmap.Config.ARGB_8888)
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        SongCover.fetcher = { _, source -> asked += source; cover }
        // The last song, written by a process that has ended.
        MusicWidgetStore(context).write(song.copy(updatedAt = 1L, pid = Process.myPid() + 1))
        MusicWidgetProvider().onAppWidgetOptionsChanged(context, manager, id, heights(102, 51))
        val until = System.currentTimeMillis() + 5_000
        while (MusicWidgetArt.bitmapFor("abcdefghijk") == null && System.currentTimeMillis() < until) Thread.sleep(10)
        assertNotNull(MusicWidgetArt.bitmapFor("abcdefghijk"))
        assertEquals(listOf("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"), asked.toList())
    }

    @Test
    fun `a paused song's service stopped by Android keeps the widget live, and Play starts it again`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        // The app's screen and players are there.
        scope.launch { PlaybackCommands.flow.collect { } }
        try {
            BackgroundPlaybackService.isRunning = true
            MusicWidget.update(context, song, live = true, playing = false)
            // About a minute after the app went to the background, Android stops the paused service.
            BackgroundPlaybackService.isRunning = false
            val look = MusicWidget.currentLook(context)
            assertTrue(look.live)
            assertFalse(look.playing)
            assertEquals(MusicWidget.ACTION_PLAY, MusicWidgetViews.playAction(look))
            MusicWidget.onButton(context, MusicWidget.ACTION_PLAY)
            // Started again as a foreground service (a widget tap allows it), with the song's name.
            val play = shadowOf(app).nextStartedService
            assertEquals("com.example.action.BG_PLAY", play.action)
            assertTrue(play.getBooleanExtra("extra_foreground", false))
            assertEquals("One More Time", play.getStringExtra("extra_title"))
            assertEquals("Daft Punk", play.getStringExtra("extra_artist"))
            assertNull(shadowOf(app).nextStartedActivity)
            // With the service running, a plain start as the notification's buttons.
            BackgroundPlaybackService.isRunning = true
            MusicWidget.onButton(context, MusicWidget.ACTION_NEXT)
            val next = shadowOf(app).nextStartedService
            assertEquals("com.example.action.BG_NEXT", next.action)
            assertFalse(next.getBooleanExtra("extra_foreground", false))
        } finally {
            scope.cancel()
        }
        // Without the app's players (swiped away) and without the service: the last song, Play opening the app.
        BackgroundPlaybackService.isRunning = false
        val gone = MusicWidgetRule.look(MusicWidgetStore(context).read(), alive = true, serviceRunning = false, playersHere = false)
        assertFalse(gone.live)
        assertEquals(MusicWidget.ACTION_PLAY_LAST, MusicWidgetViews.playAction(gone))
    }

    @Test
    fun `the widget's taps act only when they opened the screen`() {
        assertTrue(MusicWidget.actsOnLaunch(restored = false, intentFlags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        // Android recreated the screen, or Recents opened it again with the old intent.
        assertFalse(MusicWidget.actsOnLaunch(restored = true, intentFlags = 0))
        assertFalse(
            MusicWidget.actsOnLaunch(
                restored = false,
                intentFlags = android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY or android.content.Intent.FLAG_ACTIVITY_NEW_TASK
            )
        )
    }

    @Test
    fun `Play after the app was swiped away opens the app with the last song`() {
        val pi = MusicWidgetViews.activityIntent(context, MusicWidget.ACTION_PLAY_LAST, MusicWidgetViews.REQUEST_PLAY_LAST)
        val shadow = shadowOf(pi)
        assertTrue(shadow.isActivityIntent)
        assertEquals(MusicWidget.ACTION_PLAY_LAST, shadow.savedIntent.action)
        assertEquals(MainActivity::class.java.name, shadow.savedIntent.component?.className)
        // The buttons are broadcasts to the receiver that is not exported.
        val button = shadowOf(MusicWidgetViews.buttonIntent(context, MusicWidget.ACTION_NEXT))
        assertTrue(button.isBroadcastIntent)
        assertEquals(MusicWidgetButtons::class.java.name, button.savedIntent.component?.className)
    }

    @Test
    fun `a tap on a widget drawn before the process died opens the app and the widget goes idle`() {
        // Written by a process that has since died (another pid), as "playing".
        MusicWidgetStore(context).write(song.copy(live = true, playing = true, updatedAt = System.currentTimeMillis(), pid = Process.myPid() + 1))
        // The receiver's process is kept until the redraw is done.
        val finished = java.util.concurrent.CountDownLatch(1)
        MusicWidget.onButton(context, MusicWidget.ACTION_PLAY) { finished.countDown() }
        assertTrue(finished.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val state = MusicWidgetStore(context).read()
        assertFalse(state.live || state.playing)
        assertEquals("abcdefghijk", state.videoId)
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(MusicWidget.ACTION_PLAY_LAST, started.action)
        assertNull(shadowOf(app).nextStartedService)
        // Next or previous there: nothing to skip, and no app opened.
        MusicWidget.onButton(context, MusicWidget.ACTION_NEXT)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `with the player there a tap goes through the playback service`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        // A player listens (the app's screen), and the service runs.
        scope.launch { PlaybackCommands.flow.collect { } }
        try {
            BackgroundPlaybackService.isRunning = true
            MusicWidget.update(context, song, live = true, playing = true)
            assertTrue(MusicWidget.currentLook(context).live)
            MusicWidget.onButton(context, MusicWidget.ACTION_PAUSE)
            val service = shadowOf(app).nextStartedService
            assertEquals(BackgroundPlaybackService::class.java.name, service.component?.className)
            assertEquals("com.example.action.BG_PAUSE", service.action)
            assertNull(shadowOf(app).nextStartedActivity)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the app writes only changes, and a video taking over leaves the last song idle`() {
        MusicWidget.update(context, song, live = true, playing = true)
        val first = MusicWidgetStore(context).read()
        assertTrue(first.live && first.playing)
        assertEquals(Process.myPid(), first.pid)
        Thread.sleep(5)
        MusicWidget.update(context, song, live = true, playing = true)
        assertEquals(first.updatedAt, MusicWidgetStore(context).read().updatedAt)
        // Not live: never shown as playing.
        MusicWidget.update(context, song, live = false, playing = true)
        assertFalse(MusicWidgetStore(context).read().playing)
        // A video in the normal player: the song stays, not playing.
        MusicWidget.update(context, song, live = true, playing = true)
        MusicWidget.update(context, null, live = true, playing = true)
        val after = MusicWidgetStore(context).read()
        assertEquals("abcdefghijk", after.videoId)
        assertFalse(after.live || after.playing)
        // The session ended (mini-player closed, the app's screen gone).
        MusicWidget.update(context, song, live = true, playing = false)
        MusicWidget.sessionEnded(context)
        assertFalse(MusicWidgetStore(context).read().live)
    }

    @Test
    fun `a placed widget is drawn from the stored state with the song's picture`() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidget(MusicWidgetProvider::class.java, R.layout.widget_music_strip)
        MusicWidgetArt.putForTest("abcdefghijk", Bitmap.createBitmap(MusicWidgetArt.SIZE_PX, MusicWidgetArt.SIZE_PX, Bitmap.Config.ARGB_8888))
        BackgroundPlaybackService.isRunning = true
        MusicWidgetStore(context).write(song.copy(live = true, playing = true, updatedAt = System.currentTimeMillis(), pid = Process.myPid()))
        MusicWidget.refreshNow(context)
        val view = shadowOf(manager).getViewFor(id)
        assertEquals("One More Time", view.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("Pause", view.findViewById<ImageButton>(R.id.widget_play).contentDescription)
        // The service ends (swiped away): drawn again as the last song with Play.
        BackgroundPlaybackService.isRunning = false
        MusicWidget.refreshNow(context)
        val idle = shadowOf(manager).getViewFor(id)
        assertEquals("Play", idle.findViewById<ImageButton>(R.id.widget_play).contentDescription)
        assertFalse(idle.findViewById<ImageButton>(R.id.widget_next).isEnabled)
    }

    @Test
    fun `the cover is the square in the middle of YouTube's picture`() {
        // hqdefault: 4:3 with black bars around the 16:9 picture.
        assertEquals(android.graphics.Rect(105, 45, 375, 315), MusicWidgetArt.coverRect(480, 360))
        // mqdefault (a download's saved picture): 16:9.
        assertEquals(android.graphics.Rect(70, 0, 250, 180), MusicWidgetArt.coverRect(320, 180))
        val cover = MusicWidgetArt.squareCover(Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888), MusicWidgetArt.SIZE_PX)
        assertEquals(MusicWidgetArt.SIZE_PX, cover.width)
        assertEquals(MusicWidgetArt.SIZE_PX, cover.height)
    }
}
