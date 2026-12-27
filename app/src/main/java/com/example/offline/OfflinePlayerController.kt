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
import kotlinx.coroutines.Dispatchers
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
            override fun onPlayerError(error: PlaybackException) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            }
        })
        activity.lifecycleScope.launch {
            viewModel.offlinePlayRequests.collect { request -> play(request.items, request.index, request.startMs) }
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

    fun play(items: List<OfflineItemEntity>, index: Int, startMs: Long = 0L) {
        if (released || items.isEmpty()) return
        activity.lifecycleScope.launch {
            // Cover images are read from disk off the main thread.
            val mediaItems = withContext(Dispatchers.IO) { items.map { mediaItem(it) } }
            if (released) return@launch
            queue = items
            pausedAtEnd = false
            player.setMediaItems(mediaItems, index.coerceIn(0, items.lastIndex), startMs.coerceAtLeast(0L))
            player.prepare()
            player.play()
        }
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
                anchorRate = anchorRate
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

/** A playing download reports its position this often while the app is hidden (every second on screen). */
private const val HIDDEN_POSITION_MS = 10_000L

private const val ANCHOR_SLACK_MS = 50L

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
