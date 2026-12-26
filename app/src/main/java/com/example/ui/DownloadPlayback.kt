package com.example.ui

import com.example.data.OFFLINE_URL_PREFIX
import com.example.data.WebVideoState

/** Questions about the download the app's own player holds (OfflinePlayerController). */
object DownloadPlayback {
    /**
     * The download [itemId] is the one in the app's player (playing or paused): the player
     * reports it as `offline:<item id>` ([WebVideoState.ofDownload]). Deleting it must stop it.
     */
    fun isPlayingItem(source: PlaybackSource, state: WebVideoState, itemId: String): Boolean =
        source == PlaybackSource.OFFLINE && itemId.isNotBlank() && state.url == OFFLINE_URL_PREFIX + itemId
}
