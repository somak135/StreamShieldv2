package com.example.service

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class PlaybackCommand { PLAY, PAUSE, TOGGLE, STOP, NEXT, PREVIOUS }

/**
 * Process-wide channel for media controls that do not originate in the UI (notification buttons,
 * lock screen, headset, PiP window). The browser controller turns them into page commands.
 */
object PlaybackCommands {
    private val commands = MutableSharedFlow<PlaybackCommand>(extraBufferCapacity = 8)
    val flow: SharedFlow<PlaybackCommand> = commands.asSharedFlow()

    fun send(command: PlaybackCommand) {
        commands.tryEmit(command)
    }

    private val seekRequests = MutableSharedFlow<Long>(extraBufferCapacity = 8)

    /**
     * Seeks from the notification's seek bar (ms), taken by the player that plays: the web page
     * (BrowserController) or the downloads player. The player's next report re-anchors the
     * notification's position.
     */
    val seeks: SharedFlow<Long> = seekRequests.asSharedFlow()

    fun seekTo(ms: Long) {
        seekRequests.tryEmit(ms.coerceAtLeast(0L))
    }

    /** A player listens in this process (the app's screen and its players were made). */
    val hasListeners: Boolean get() = commands.subscriptionCount.value > 0
}
