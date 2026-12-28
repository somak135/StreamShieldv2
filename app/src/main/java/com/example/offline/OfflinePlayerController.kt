package com.example.offline

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.data.OfflineItemEntity
import com.example.data.WebVideoState
import com.example.download.OfflineStorage
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.ui.PlaybackSource
import com.example.ui.StreamShieldViewModel
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.PlayerMessage
import com.example.engine.SponsorSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Plays downloaded files (no network). Reports its state to the view model in the same shape as
 * the web player, so the mini-player, notification, lock screen, PiP and history work the same,
 * and takes the media buttons while it is the active player.
 */
class OfflinePlayerController(
    private val activity: ComponentActivity,
    private val viewModel: StreamShieldViewModel
) {
    val player: ExoPlayer = ExoPlayer.Builder(activity)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            /* handleAudioFocus = */ true
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    /**
     * What the downloads player's own controls drive: the player, except that Play and Next on a
     * downloaded song standing in for YouTube Music go back to YouTube Music once the connection
     * is back ([returnsToMusic]), as the bar's and the notification's do.
     */
    private val controlsPlayer = object : ForwardingPlayer(player) {
        // Play on an ended queue: Media3's play button seeks to the start first
        // (Util.handlePlayButtonAction), and only then plays, when the song no longer reads as
        // ended. So the return is decided at that seek, and the play() that follows is skipped.
        private var playTakenUntil = 0L

        override fun seekToDefaultPosition() {
            if (player.playbackState == Player.STATE_ENDED && returnsToMusic(next = false)) {
                playTakenUntil = SystemClock.uptimeMillis() + PLAY_AFTER_SEEK_MS
                return
            }
            super.seekToDefaultPosition()
        }

        override fun play() {
            if (SystemClock.uptimeMillis() < playTakenUntil) {
                playTakenUntil = 0L
                return
            }
            if (!returnsToMusic(next = false)) super.play()
        }

        // Next stays usable on the last downloaded song standing in: it goes back to YouTube
        // Music (with nothing to return to, it does what ExoPlayer's Next does there: nothing).
        override fun isCommandAvailable(command: Int): Boolean =
            super.isCommandAvailable(command) || (command == Player.COMMAND_SEEK_TO_NEXT && viewModel.standingInForMusic)

        override fun getAvailableCommands(): Player.Commands {
            val commands = super.getAvailableCommands()
            if (!viewModel.standingInForMusic || commands.contains(Player.COMMAND_SEEK_TO_NEXT)) return commands
            return commands.buildUpon().add(Player.COMMAND_SEEK_TO_NEXT).build()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady && !player.playWhenReady && returnsToMusic(next = false)) return
            super.setPlayWhenReady(playWhenReady)
        }

        override fun seekToNext() {
            if (!returnsToMusic(next = true)) super.seekToNext()
        }

        override fun seekToNextMediaItem() {
            if (!returnsToMusic(next = true)) super.seekToNextMediaItem()
        }
    }

    /** Created once and moved between hosts (like the WebViews). */
    // Screen-on is handled by the activity (only while a video plays), not by this view.
    val playerView: PlayerView = PlayerView(activity).apply {
        player = controlsPlayer
    }

    private var queue: List<OfflineItemEntity> = emptyList()
    private var released = false
    /** Play, make-ready and append requests change the list one at a time, in the order they came. */
    private val listLock = Mutex()
    /**
     * SponsorBlock's non-music parts of the saved songs playing in the background (by video id;
     * StreamShieldViewModel.offlineSkips), and the player messages that skip them.
     */
    private var skips: Map<String, List<SponsorSegment>> = emptyMap()
    private val skipMessages = ArrayList<PlayerMessage>()
    // Declared before init: its collectors post here (properties are set in textual order).
    private val mainHandler = Handler(Looper.getMainLooper())
    private var positionJob: Job? = null
    /** Paused at the end of a song because the app asked so (back to YouTube Music next). */
    private var pausedAtEnd = false

    /**
     * The notification's exact position (WebVideoState.anchorMs and the rest): taken only when
     * playback jumps (a seek or the next item, play/pause, waiting for data, the speed), so the
     * reports every second change nothing for the notification.
     */
    private var anchorMs = -1L
    private var anchorAt = 0L
    private var anchorRate = 0f

    private fun takeAnchor() {
        val ms = player.currentPosition.coerceAtLeast(0L)
        val at = System.currentTimeMillis()
        val rate = if (player.isPlaying) player.playbackParameters.speed else 0f
        // Where the anchor already says it is (an event that moved nothing): kept, so nothing new
        // goes to the notification.
        if (anchorMs >= 0 && rate == anchorRate && abs(anchorMs + ((at - anchorAt) * anchorRate).toLong() - ms) <= ANCHOR_SLACK_MS) return
        anchorMs = ms
        anchorAt = at
        anchorRate = rate
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(*ANCHOR_EVENTS)) takeAnchor()
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED)) applyVolume()
                if (skips.isNotEmpty()) {
                    if (events.contains(Player.EVENT_TIMELINE_CHANGED)) scheduleSkips()
                    else if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) skipIfInside()
                }
                publish()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                pausedAtEnd = !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) viewModel.onOfflineSoundTaken()
            }

            // Position updates (mini-player bar, history) only while something plays: every
            // second on screen, every 10 s when nobody sees them (as the web player reports).
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                positionJob?.cancel()
                positionJob = if (isPlaying) {
                    activity.lifecycleScope.launch {
                        var lastAt = 0L
                        while (true) {
                            delay(1_000L)
                            val now = SystemClock.elapsedRealtime()
                            if (viewModel.appVisible.value || now - lastAt >= HIDDEN_POSITION_MS) {
                                lastAt = now
                                publish()
                            }
                        }
                    }
                } else null
            }

            // A file that is gone (deleted by the smart-download refresh or a file manager):
            // skip to the next one instead of stopping.
            // Not for a list only made ready while YouTube Music's page plays (it would start).
            // Saved songs playing in the background (strictly in YouTube Music's order): the page
            // plays that song itself; skipping it would break the order, and an error on the last
            // song left the player idle and the page held, silent, until a tap.
            override fun onPlayerError(error: PlaybackException) {
                if (viewModel.playbackSource.value != PlaybackSource.OFFLINE) return
                val failed = queue.getOrNull(player.currentMediaItemIndex)
                if (failed != null && viewModel.onBackgroundSongFailed(failed.videoId, player.currentPosition)) return
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            }
        })
        // Each request runs in its own coroutine, so the collectors never suspend (the view model's
        // flows have small buffers, and a request refused there would be lost: a switch whose
        // start never came left the page held and nothing playing). [listLock] is fair, and
        // Main.immediate runs each launch up to the lock at once, so requests keep their order.
        activity.lifecycleScope.launch {
            viewModel.offlinePlayRequests.collect { request ->
                activity.lifecycleScope.launch { play(request.items, request.index, request.startMs, request.play) }
            }
        }
        // Saved songs found while they play in the background go at the end of the list.
        activity.lifecycleScope.launch {
            viewModel.offlineAppendRequests.collect { items -> activity.lifecycleScope.launch { append(items) } }
        }
        activity.lifecycleScope.launch {
            viewModel.offlineSkips.collect { parts ->
                skips = parts
                scheduleSkips()
            }
        }
        // Downloaded songs playing while the connection was gone: once it is back, stop at the
        // end of the song (YouTube Music continues then).
        activity.lifecycleScope.launch {
            viewModel.offlinePauseAtEnd.collect { pause -> player.pauseAtEndOfMediaItems = pause }
        }
        activity.lifecycleScope.launch {
            viewModel.playbackSource.collect { source ->
                if (source != PlaybackSource.OFFLINE && player.isPlaying) player.pause()
            }
        }
        activity.lifecycleScope.launch {
            PlaybackCommands.flow.collect { command ->
                if (viewModel.playbackSource.value != PlaybackSource.OFFLINE) return@collect
                when (command) {
                    PlaybackCommand.PAUSE, PlaybackCommand.STOP -> player.pause()
                    PlaybackCommand.PREVIOUS -> previous()
                    // Play and Next may hand the song back to YouTube Music, which switches the
                    // source to the web player. Done once every collector of this command has
                    // seen it (posted after them, whatever the order they subscribed in), so the
                    // browser controller never takes the same command as the web player's too.
                    else -> mainHandler.post { onPlayOrNext(command) }
                }
            }
        }
        activity.lifecycleScope.launch {
            // The notification's seek bar (the seek's position discontinuity re-anchors it).
            PlaybackCommands.seeks.collect { ms ->
                if (viewModel.playbackSource.value == PlaybackSource.OFFLINE) player.seekTo(ms)
            }
        }
        activity.lifecycleScope.launch {
            viewModel.preferences.collect { prefs ->
                player.setPlaybackSpeed(prefs.playbackSpeed)
                player.repeatMode = Player.REPEAT_MODE_OFF
                // "Volume levelling" turned on or off: the song playing changes at once.
                applyVolume()
            }
        }
    }

    /**
     * A tap on Play or Next: with downloaded songs standing in for YouTube Music and the
     * connection back, YouTube Music takes over at once (the view model decides; true then, and
     * this player leaves the tap alone).
     */
    private fun returnsToMusic(next: Boolean): Boolean {
        if (released || viewModel.playbackSource.value != PlaybackSource.OFFLINE) return false
        val item = queue.getOrNull(player.currentMediaItemIndex) ?: return false
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        return viewModel.returnToMusicOnTap(
            next, item.videoId, player.currentPosition, duration,
            ended = player.playbackState == Player.STATE_ENDED || pausedAtEnd
        )
    }

    /** The media buttons' Play, Play/pause and Next, once every collector has seen them. */
    private fun onPlayOrNext(command: PlaybackCommand) {
        if (released || viewModel.playbackSource.value != PlaybackSource.OFFLINE) return
        when (command) {
            PlaybackCommand.PLAY -> if (!returnsToMusic(next = false)) player.play()
            PlaybackCommand.TOGGLE -> if (player.isPlaying) player.pause() else if (!returnsToMusic(next = false)) play()
            PlaybackCommand.NEXT -> if (!returnsToMusic(next = true) && player.hasNextMediaItem()) player.seekToNextMediaItem()
            else -> Unit
        }
    }

    private fun play() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        pausedAtEnd = false
        player.play()
    }

    /**
     * Plays [items] from [index] ([start] false: makes them ready, paused, for a switch that
     * comes at a song's end; with no items, lets such a list go unless this player is the one
     * playing). Main thread; one request at a time ([listLock]).
     */
    private suspend fun play(items: List<OfflineItemEntity>, index: Int, startMs: Long = 0L, start: Boolean = true) {
        if (released) return
        listLock.withLock {
            if (released) return
            if (items.isEmpty()) {
                if (!start && viewModel.playbackSource.value != PlaybackSource.OFFLINE && !player.playWhenReady) {
                    player.stop()
                    player.clearMediaItems()
                    queue = emptyList()
                }
                return
            }
            val at = index.coerceIn(0, items.lastIndex)
            // The same list made ready ahead (and not played since): it starts at once.
            if (start && queue.map { it.id } == items.map { it.id } && !player.playWhenReady &&
                player.playbackState != Player.STATE_IDLE && player.mediaItemCount == items.size
            ) {
                pausedAtEnd = false
                if (player.currentMediaItemIndex != at || player.currentPosition != startMs.coerceAtLeast(0L)) {
                    player.seekTo(at, startMs.coerceAtLeast(0L))
                }
                applyVolume()
                player.play()
                // A non-music part at the song's start (not skipped while only made ready).
                skipIfInside()
                return
            }
            // Cover images are read from disk off the main thread.
            val mediaItems = withContext(Dispatchers.IO) { items.map { mediaItem(it) } }
            if (released) return
            queue = items
            pausedAtEnd = false
            player.setMediaItems(mediaItems, at, startMs.coerceAtLeast(0L))
            // Before the first sound (the timeline event comes a moment later).
            applyVolume()
            player.prepare()
            if (start) player.play() else player.playWhenReady = false
        }
    }

    /** Adds [items] at the end of the list (saved songs that follow it in YouTube Music's queue). */
    private suspend fun append(items: List<OfflineItemEntity>) {
        if (released || items.isEmpty()) return
        listLock.withLock {
            if (released || queue.isEmpty()) return
            val mediaItems = withContext(Dispatchers.IO) { items.map { mediaItem(it) } }
            if (released) return
            queue = queue + items
            player.addMediaItems(mediaItems)
        }
    }

    // ---- SponsorBlock's non-music parts in saved songs played in the background ----

    /** One player message at the start of each part of each song on the list (main looper). */
    private fun scheduleSkips() {
        skipMessages.forEach { it.cancel() }
        skipMessages.clear()
        if (released || skips.isEmpty()) return
        val current = player.currentMediaItemIndex
        val position = player.currentPosition
        queue.forEachIndexed { i, item ->
            if (i >= player.mediaItemCount) return@forEachIndexed
            skips[item.videoId]?.forEach { part ->
                val startMs = (part.start * 1000).toLong()
                // A part already reached in the song playing is skipped below.
                if (i < current || (i == current && position >= startMs)) return@forEach
                skipMessages += player.createMessage { _, _ -> skipPart(i, part) }
                    .setLooper(Looper.getMainLooper())
                    .setPosition(i, startMs)
                    .setDeleteAfterDelivery(true)
                    .send()
            }
        }
        skipIfInside()
    }

    /**
     * The song playing is inside one of its parts (it started there, or came to it): skipped. Not
     * for a list only made ready (paused): the parts are now looked up before the switch, and a
     * seek there would be undone when the list starts, and counted though nothing played.
     */
    private fun skipIfInside() {
        if (released || !player.playWhenReady) return
        val i = player.currentMediaItemIndex
        val item = queue.getOrNull(i) ?: return
        val position = player.currentPosition
        skips[item.videoId]?.firstOrNull { position >= (it.start * 1000).toLong() - 500 && position < (it.end * 1000).toLong() - SKIP_MIN_LEFT_MS }
            ?.let { skipPart(i, it) }
    }

    private fun skipPart(index: Int, part: SponsorSegment) {
        if (released || player.currentMediaItemIndex != index) return
        val startMs = (part.start * 1000).toLong()
        val endMs = (part.end * 1000).toLong()
        val position = player.currentPosition
        if (position < startMs - 1_000L || position >= endMs - SKIP_MIN_LEFT_MS) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        // A part to the song's end: its last moment still plays, so the song ends as songs do
        // (a pause at its end, when asked, still applies).
        val target = if (duration != null && endMs >= duration - SKIP_MIN_LEFT_MS) duration - SKIP_MIN_LEFT_MS else endMs
        if (target <= position) return
        player.seekTo(index, target)
        viewModel.onBackgroundSkip()
    }

    private fun previous() {
        if (player.currentPosition > 5_000L || !player.hasPreviousMediaItem()) {
            player.seekTo(0L)
        } else {
            player.seekToPreviousMediaItem()
        }
    }

    private fun mediaItem(item: OfflineItemEntity): MediaItem {
        val thumb = OfflineStorage.thumbnailFile(activity, item.videoId)
        val artwork = if (thumb.exists()) runCatching { thumb.readBytes() }.getOrNull() else null
        val metadata = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.channelName)
            .apply { if (artwork != null) setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
            .build()
        return MediaItem.Builder()
            .setMediaId(item.id)
            .setUri(OfflineStorage.playableUri(item.location))
            .setMediaMetadata(metadata)
            .build()
    }

    /**
     * The song playing gets its own volume ([Levelling], else 1): set when the list changes and
     * at each move to another song. Media3 applies it to the audio output at once, so the first
     * moment of a song may still play at the previous song's volume, and when "Volume levelling" is
     * turned on or off (the preferences collector). A song saved for later and a downloaded song
     * (DownloadLoudness) play as loud as YouTube Music's page would play them; videos, songs whose
     * loudness is not known and everything with the setting off play at 1. The
     * loudness is looked up here, not when the song joined the list: the cache's own request for
     * it ends after the song is already playable (and often already on the list).
     */
    private fun applyVolume() {
        if (released) return
        val item = queue.getOrNull(player.currentMediaItemIndex)
        val levelling = item?.let { song -> viewModel.savedSongLevelling(song)?.let { (db, volume) -> Levelling(song.videoId, db, volume) } }
        val volume = levelling?.volume ?: 1f
        if (player.volume == volume) return
        player.volume = volume
        if (levelling != null) {
            try {
                android.util.Log.i(
                    "StreamShield",
                    "Volume: ${levelling.videoId} loudness %.2f dB -> volume %.3f".format(java.util.Locale.ROOT, levelling.loudnessDb, volume)
                )
            } catch (_: Throwable) {
            }
        }
    }

    /** A saved or downloaded song's loudness above YouTube Music's target and the volume it plays at. */
    private data class Levelling(val videoId: String, val loudnessDb: Double, val volume: Float)

    private fun publish() {
        if (released) return
        val item = queue.getOrNull(player.currentMediaItemIndex) ?: return
        val durationMs = player.duration
        val durationSec = if (durationMs != C.TIME_UNSET && durationMs > 0) (durationMs / 1000).toInt() else item.durationSec
        val size = player.videoSize
        viewModel.onOfflineState(
            WebVideoState.ofDownload(
                item,
                durationSec = durationSec,
                positionSec = (player.currentPosition / 1000).toInt(),
                isPlaying = player.isPlaying,
                ended = player.playbackState == Player.STATE_ENDED || pausedAtEnd,
                videoWidth = size.width,
                videoHeight = size.height,
                anchorMs = anchorMs,
                anchorAt = anchorAt,
                anchorRate = anchorRate,
                playRequested = meansToPlay(player.playWhenReady, player.playbackState)
            )
        )
    }

    fun release() {
        if (released) return
        released = true
        positionJob?.cancel()
        playerView.player = null
        player.release()
    }
}

/**
 * The player means to play: asked to (playWhenReady) and ready or buffering, whether or not it
 * sounds this moment (a seek, data coming, a call holding the sound: ExoPlayer's isPlaying is
 * false then). What the playback service's "playing" follows for a download
 * ([WebVideoState.playRequested]), as Media3's own session service does; a seek's moment of
 * buffering took the service out of the foreground for good while the app was hidden.
 */
internal fun meansToPlay(playWhenReady: Boolean, playbackState: Int): Boolean =
    playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

/** A playing download reports its position this often while the app is hidden (every second on screen). */
private const val HIDDEN_POSITION_MS = 10_000L

private const val ANCHOR_SLACK_MS = 50L

/** A part ending closer than this (ms) is not skipped; a part to the song's end leaves this much. */
private const val SKIP_MIN_LEFT_MS = 300L

/** How soon after the play button's seek on an ended queue its play() follows (same call). */
private const val PLAY_AFTER_SEEK_MS = 500L

/** The player's events after which the notification's position is taken again. */
private val ANCHOR_EVENTS = intArrayOf(
    Player.EVENT_POSITION_DISCONTINUITY,
    Player.EVENT_MEDIA_ITEM_TRANSITION,
    Player.EVENT_IS_PLAYING_CHANGED,
    Player.EVENT_PLAYBACK_STATE_CHANGED,
    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
    Player.EVENT_TIMELINE_CHANGED
)
