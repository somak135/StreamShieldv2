package com.example.lyrics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

/** What the Lyrics sheet shows. */
enum class LyricsStatus { LOADING, FOUND, NONE, NO_CONNECTION, FAILED, BUSY }

/** Which player the sheet follows: YouTube Music's page, or the player for downloads. */
enum class LyricsPlayer { WEB, OFFLINE }

data class LyricsUiState(
    val open: Boolean = false,
    val player: LyricsPlayer = LyricsPlayer.WEB,
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val status: LyricsStatus = LyricsStatus.LOADING,
    val lyrics: Lyrics? = null
)

/** The line start times the page reports lines against (shield.js `setLyricTimes`). */
data class PageLyricTimes(val videoId: String, val timesJson: String)

/**
 * The Lyrics sheet's state (view model; main thread unless noted). The sheet follows the song
 * that plays: a new song is looked up only while the sheet is open and the app is visible (a
 * song changing with the screen off waits until the app is seen again). While it shows synced
 * lyrics of a song in YouTube Music's page, [pageTimes] hands the page the line times once; the
 * page reports the line only when it changes ([onLine]), never while the app is hidden.
 */
class LyricsController(
    private val scope: CoroutineScope,
    private val service: () -> LyricsService
) {
    private val _state = MutableStateFlow(LyricsUiState())
    val state: StateFlow<LyricsUiState> = _state.asStateFlow()

    /** The line playing in YouTube Music's page (-1: none yet). Downloads compute theirs in the sheet. */
    private val _line = MutableStateFlow(-1)
    val line: StateFlow<Int> = _line.asStateFlow()

    /** Open or not, alone: the app's top level reads this, not every line change. */
    val open: StateFlow<Boolean> = _state.map { it.open }.stateIn(scope, SharingStarted.Eagerly, false)

    val pageTimes: StateFlow<PageLyricTimes?> = _state.map { s ->
        val lyrics = s.lyrics
        if (s.open && s.player == LyricsPlayer.WEB && s.status == LyricsStatus.FOUND && lyrics != null && lyrics.synced && lyrics.lines.isNotEmpty()) {
            PageLyricTimes(s.videoId, lyrics.times.joinToString(",", "[", "]"))
        } else null
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private var job: Job? = null
    private var visible = true
    /** The song playing now (for the sheet: followed while open). */
    private var current: Pair<LyricsSong, LyricsPlayer>? = null

    // YouTube Music's own details of recent songs (shield.js onLyricsInfo), newest last.
    private val hints = object : LinkedHashMap<String, YtmLyricsHint>(HINTS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, YtmLyricsHint>?) = size > HINTS
    }

    /** Opens the sheet on the song playing ([song]: null while its details are not known yet). */
    fun open(song: LyricsSong?, player: LyricsPlayer) {
        current = song?.let { it to player }
        _line.value = -1
        _state.value = LyricsUiState(open = true, player = player)
        if (song != null) show(song, player, force = false)
    }

    fun close() {
        job?.cancel()
        job = null
        _line.value = -1
        if (_state.value.open) _state.value = LyricsUiState()
    }

    /** "Try again" after a failure or no connection. */
    fun retry() {
        val s = _state.value
        val now = current ?: return
        if (s.open && now.first.videoId == s.videoId) show(now.first, now.second, force = true)
    }

    /**
     * The song playing changed, or its details arrived ([song] null: nothing playing). Followed at
     * once while the sheet is open and the app visible; otherwise when the app is seen again.
     */
    fun onSong(song: LyricsSong?, player: LyricsPlayer) {
        current = song?.let { it to player }
        val s = _state.value
        if (!s.open || !visible || song == null) return
        if (song.videoId != s.videoId || player != s.player) show(song, player, force = false)
    }

    fun onVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) return
        val s = _state.value
        val now = current ?: return
        if (s.open && (now.first.videoId != s.videoId || now.second != s.player)) show(now.first, now.second, force = false)
    }

    /** The page's report of the line playing ({videoId, index}), main thread. */
    fun onLine(videoId: String, index: Int) {
        val s = _state.value
        if (!s.open || s.player != LyricsPlayer.WEB || videoId != s.videoId) return
        val count = s.lyrics?.lines?.size ?: 0
        _line.value = if (index in 0 until count) index else -1
    }

    /** YouTube Music's details of a song ({videoId, title, artist, dur, lyricsId, hasLyrics}); any thread. */
    fun onHint(json: String) {
        val o = try { JSONObject(json) } catch (_: Exception) { return }
        val id = o.optString("videoId")
        if (!VIDEO_ID.matches(id)) return
        val hint = YtmLyricsHint(
            videoId = id,
            title = o.optString("title").take(300),
            artist = o.optString("artist").take(300),
            durationSec = o.optInt("dur"),
            lyricsId = o.optString("lyricsId").takeIf { it.startsWith("MPLYt_") }.orEmpty(),
            hasLyrics = o.optBoolean("hasLyrics", true)
        )
        synchronized(hints) { hints[id] = hint }
    }

    fun hintFor(videoId: String): YtmLyricsHint? = synchronized(hints) { hints[videoId] }

    private fun show(song: LyricsSong, player: LyricsPlayer, force: Boolean) {
        job?.cancel()
        val hint = hintFor(song.videoId)
        _line.value = -1
        _state.value = LyricsUiState(
            open = true,
            player = player,
            videoId = song.videoId,
            title = hint?.title?.takeIf { it.isNotBlank() } ?: song.title,
            artist = hint?.artist?.takeIf { it.isNotBlank() } ?: song.artist,
            status = LyricsStatus.LOADING
        )
        job = scope.launch {
            // A download's lyrics are kept with it (for downloads made before lyrics, or with them off).
            val result = service().load(song, hint, force, keep = player == LyricsPlayer.OFFLINE)
            val s = _state.value
            if (!s.open || s.videoId != song.videoId) return@launch
            _state.value = when (result) {
                is LyricsResult.Found -> s.copy(status = LyricsStatus.FOUND, lyrics = result.lyrics)
                LyricsResult.NotFound -> s.copy(status = LyricsStatus.NONE)
                LyricsResult.NoConnection -> s.copy(status = LyricsStatus.NO_CONNECTION)
                is LyricsResult.Failed -> s.copy(status = if (result.busy) LyricsStatus.BUSY else LyricsStatus.FAILED)
            }
        }
    }

    companion object {
        private const val HINTS = 30
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    }
}
