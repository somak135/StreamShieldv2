package com.example.data

import android.content.Context
import com.example.ai.AskPrompts
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "streamshield_prefs")

/** The app's theme setting: follow the phone (the default), or always light or dark. */
object ThemeMode {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    fun of(value: String?): String = if (value == LIGHT || value == DARK) value else SYSTEM
}

data class ShieldPreferencesState(
    /** [ThemeMode]; the old on/off "dark mode" set by hand maps to light or dark. */
    val themeMode: String = ThemeMode.SYSTEM,
    val adBlockEnabled: Boolean = true,
    val sponsorSkipEnabled: Boolean = true,
    val backgroundPlayEnabled: Boolean = true,
    val autoPipOnLeave: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val rememberSpeedAcrossVideos: Boolean = true,
    /** When on, nothing is added to the watch history. */
    val historyPaused: Boolean = false,
    /** Move on to the next video / song when one ends (also in the background and in PiP). */
    val autoplayEnabled: Boolean = true,
    /**
     * "Hide Shorts": no Shorts in the app's subscription lists, nor on YouTube's pages (search,
     * channels, under videos; shield.js). A Shorts link opened still plays. On by default. Off,
     * the Shorts tab is there (ShortsTab) and Shorts opened from lists or links play in it.
     */
    val hideShorts: Boolean = true,
    /**
     * "Original audio and titles": videos play their own sound, not a dub (YouTube's AI voices
     * included), and show their own titles, not YouTube's translation (shield.js). On by default.
     */
    val originalAudio: Boolean = true,
    /**
     * "Video quality" on Wi-Fi and on mobile data ([VideoQuality], [NetworkKind]): Auto (YouTube's
     * own choice, the default) or a quality videos on m.youtube.com play in (shield.js).
     */
    val qualityWifi: VideoQuality = VideoQuality.AUTO,
    val qualityMobile: VideoQuality = VideoQuality.AUTO,
    /** Daily automatic backup into a folder the user picked (a persisted document-tree URI). */
    val autoBackupEnabled: Boolean = false,
    val autoBackupFolder: String = "",
    val lastAutoBackupAt: Long = 0L,
    /** Diagnostics: a short note with the start time each time a video starts. Off unless turned on. */
    val showStartTime: Boolean = false,
    /** "Ask about this video" (Gemini, the user's own key): the ✦ button and its sheet. Off by default. */
    val askEnabled: Boolean = false,
    /** The language Ask writes in (an English name from [AskPrompts.LANGUAGES]); another only when asked in the chat. */
    val askLanguage: String = AskPrompts.DEFAULT_LANGUAGE,
    /** Look once a day for a newer build on GitHub (update/UpdateRule.kt). On by default. */
    val updateChecks: Boolean = true,
    /**
     * "Test builds": updates from every push to main instead of numbered releases
     * (update/UpdateRule.kt, UpdateChannel). Off by default on every phone, also one that had been
     * updating from every push before channels existed: test builds are opt-in (the owner's
     * decision, December 2026).
     */
    val nightlyUpdates: Boolean = false,
    /**
     * Library sync's post box address (Settings → Sync → Post box); empty = the build's own
     * (BuildConfig.SYNC_URL). Only used to start syncing: a device that joins takes the address
     * from the code it scans.
     */
    val syncServerUrl: String = "",
    /** Smart downloads (music only) size in MB; 0 = off. */
    val smartSizeMb: Int = 1024,
    /** Keep the next songs of YouTube Music's queue downloaded while music plays (up-next cache). */
    val upNextCacheEnabled: Boolean = true,
    /**
     * "Still watching?" after this many minutes without a touch while something plays; 0 = off.
     * One of [SleepRule.STILL_WATCHING_CHOICES], or another time (at least 15) from a backup.
     */
    val stillWatchingMinutes: Int = SleepRule.STILL_WATCHING_DEFAULT_MIN,
    /** Remembered download quality: video height, 0 = audio only, -1 = ask each time. */
    val lastSmartRefreshAt: Long = 0L,
    val smartSummary: String = "",
    /** Starred subscriptions (channel ids): an extra boost in the Home tab's "For you", and upload alerts. */
    val starredChannels: Set<String> = emptySet(),
    /**
     * "New upload alerts" for starred channels (UploadAlerts.kt). Off by default; this phone's
     * own (it needs this phone's notification permission), so no restore turns it on: not in
     * backup files, and on only while the stored value is this installation's id ([InstallId]),
     * which Android's own backup and device transfer do not copy.
     */
    val uploadAlertsEnabled: Boolean = false,
    /** Ads removed from YouTube responses or skipped in the player. */
    val adsBlockedCount: Long = 0L,
    /** Ad / tracker network requests refused. */
    val requestsBlockedCount: Long = 0L
)

/**
 * This installation's own random id, kept in `noBackupFilesDir`: Android's Auto Backup and
 * device-to-device transfer never copy that folder, and uninstalling deletes it. A setting that
 * must not come back from a backup of this or another phone stores this id instead of `true`
 * (the settings file itself is backed up): restored elsewhere, or after a reinstall, the ids
 * differ and it reads as off. Read once per instance, on first need.
 */
internal class InstallId(private val dir: () -> File) {
    @Volatile private var cached: String? = null

    fun get(): String = cached ?: synchronized(LOCK) {
        cached ?: run {
            val file = File(dir(), FILE)
            val id = runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: UUID.randomUUID().toString().also { runCatching { file.parentFile?.mkdirs(); file.writeText(it) } }
            id.also { cached = it }
        }
    }

    companion object {
        const val FILE = "install_id"
        /** One lock for every instance: two of them must not each make an id for the same phone. */
        private val LOCK = Any()
    }
}

class UserPreferencesRepository(private val context: Context) {

    private val installId = InstallId { context.noBackupFilesDir }

    private object Keys {
        /** Before the theme setting: an on/off switch that started "on" (always dark). */
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ADBLOCK_ENABLED = booleanPreferencesKey("adblock_enabled")
        val SPONSOR_SKIP = booleanPreferencesKey("sponsor_skip")
        val BACKGROUND_PLAY = booleanPreferencesKey("background_play")
        val AUTO_PIP = booleanPreferencesKey("auto_pip")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val REMEMBER_SPEED = booleanPreferencesKey("remember_speed")
        val HISTORY_PAUSED = booleanPreferencesKey("history_paused")
        val AUTOPLAY = booleanPreferencesKey("autoplay")
        val HIDE_SHORTS = booleanPreferencesKey("hide_shorts")
        val ORIGINAL_AUDIO = booleanPreferencesKey("original_audio")
        /** [VideoQuality.key]s. */
        val QUALITY_WIFI = stringPreferencesKey("quality_wifi")
        val QUALITY_MOBILE = stringPreferencesKey("quality_mobile")
        /** The original app's "Autoplay next video" (PiP/background only); used as the default of [AUTOPLAY] until that is set. */
        val LEGACY_AUTO_ADVANCE = booleanPreferencesKey("auto_advance")
        val AUTO_BACKUP = booleanPreferencesKey("auto_backup")
        val AUTO_BACKUP_FOLDER = stringPreferencesKey("auto_backup_folder")
        val LAST_AUTO_BACKUP = longPreferencesKey("last_auto_backup")
        val SHOW_START_TIME = booleanPreferencesKey("show_start_time")
        val ASK_ENABLED = booleanPreferencesKey("ask_enabled")
        val ASK_LANGUAGE = stringPreferencesKey("ask_language")
        val UPDATE_CHECKS = booleanPreferencesKey("update_checks")
        val NIGHTLY_UPDATES = booleanPreferencesKey("nightly_updates")
        val SYNC_SERVER_URL = stringPreferencesKey("sync_server_url")
        /** Removed settings, deleted once at start ([dropRemovedSettings]). */
        val REMOVED_USB_INSPECTION = booleanPreferencesKey("usb_inspection")
        val SMART_SIZE_MB = intPreferencesKey("smart_size_mb")
        val UP_NEXT_CACHE = booleanPreferencesKey("up_next_cache")
        val STILL_WATCHING_MIN = intPreferencesKey("still_watching_min")
        /** The remembered download qualities, removed 24 Dec 2026: every download asks (the owner's choice). */
        val REMOVED_DOWNLOAD_VIDEO_QUALITY = intPreferencesKey("download_video_quality")
        val REMOVED_DOWNLOAD_MUSIC_QUALITY = intPreferencesKey("download_music_quality")
        val LAST_SMART_REFRESH = longPreferencesKey("last_smart_refresh")
        val SMART_SUMMARY = stringPreferencesKey("smart_summary")
        val STARRED_CHANNELS = stringSetPreferencesKey("starred_channels")
        /** On: this installation's [InstallId] (a restored value from elsewhere does not match); off: absent. */
        val UPLOAD_ALERTS = stringPreferencesKey("upload_alerts_device")
        // v2 keys: the v1 counters were seeded with made-up numbers, so they are not carried over.
        val ADS_BLOCKED = longPreferencesKey("ads_blocked_count_v2")
        val REQUESTS_BLOCKED = longPreferencesKey("requests_blocked_count_v2")
    }

    val preferencesFlow: Flow<ShieldPreferencesState> = context.dataStore.data.map { prefs ->
        ShieldPreferencesState(
            themeMode = prefs[Keys.THEME_MODE]?.let(ThemeMode::of)
                ?: prefs[Keys.DARK_MODE]?.let { dark -> if (dark) ThemeMode.DARK else ThemeMode.LIGHT }
                ?: ThemeMode.SYSTEM,
            adBlockEnabled = prefs[Keys.ADBLOCK_ENABLED] ?: true,
            sponsorSkipEnabled = prefs[Keys.SPONSOR_SKIP] ?: true,
            backgroundPlayEnabled = prefs[Keys.BACKGROUND_PLAY] ?: true,
            autoPipOnLeave = prefs[Keys.AUTO_PIP] ?: true,
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: 1.0f).coerceIn(0.25f, 3.0f),
            rememberSpeedAcrossVideos = prefs[Keys.REMEMBER_SPEED] ?: true,
            historyPaused = prefs[Keys.HISTORY_PAUSED] ?: false,
            autoplayEnabled = prefs[Keys.AUTOPLAY] ?: prefs[Keys.LEGACY_AUTO_ADVANCE] ?: true,
            hideShorts = prefs[Keys.HIDE_SHORTS] ?: true,
            originalAudio = prefs[Keys.ORIGINAL_AUDIO] ?: true,
            qualityWifi = VideoQuality.ofWifi(prefs[Keys.QUALITY_WIFI]),
            qualityMobile = VideoQuality.ofMobile(prefs[Keys.QUALITY_MOBILE]),
            autoBackupEnabled = prefs[Keys.AUTO_BACKUP] ?: false,
            autoBackupFolder = prefs[Keys.AUTO_BACKUP_FOLDER] ?: "",
            lastAutoBackupAt = prefs[Keys.LAST_AUTO_BACKUP] ?: 0L,
            showStartTime = prefs[Keys.SHOW_START_TIME] ?: false,
            askEnabled = prefs[Keys.ASK_ENABLED] ?: false,
            askLanguage = AskPrompts.language(prefs[Keys.ASK_LANGUAGE]),
            updateChecks = prefs[Keys.UPDATE_CHECKS] ?: true,
            nightlyUpdates = prefs[Keys.NIGHTLY_UPDATES] ?: false,
            syncServerUrl = prefs[Keys.SYNC_SERVER_URL] ?: "",
            smartSizeMb = prefs[Keys.SMART_SIZE_MB] ?: 1024,
            upNextCacheEnabled = prefs[Keys.UP_NEXT_CACHE] ?: true,
            stillWatchingMinutes = SleepRule.clampStillWatching(
                prefs[Keys.STILL_WATCHING_MIN] ?: SleepRule.STILL_WATCHING_DEFAULT_MIN
            ),
            lastSmartRefreshAt = prefs[Keys.LAST_SMART_REFRESH] ?: 0L,
            smartSummary = prefs[Keys.SMART_SUMMARY] ?: "",
            starredChannels = prefs[Keys.STARRED_CHANNELS] ?: emptySet(),
            // The install id is read only when the key is there (alerts were turned on somewhere).
            uploadAlertsEnabled = prefs[Keys.UPLOAD_ALERTS]?.let { it == installId.get() } ?: false,
            adsBlockedCount = prefs[Keys.ADS_BLOCKED] ?: 0L,
            requestsBlockedCount = prefs[Keys.REQUESTS_BLOCKED] ?: 0L
        )
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[Keys.THEME_MODE] = ThemeMode.of(mode) }
    }

    suspend fun setAdBlockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ADBLOCK_ENABLED] = enabled }
    }

    suspend fun setSponsorSkipEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SPONSOR_SKIP] = enabled }
    }

    suspend fun setBackgroundPlayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BACKGROUND_PLAY] = enabled }
    }

    suspend fun setAutoPipOnLeave(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_PIP] = enabled }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        // Snap to 0.05 steps; round (not truncate) so 1.15f does not become 1.10.
        val clamped = ((speed * 20f).roundToInt() / 20f).coerceIn(0.25f, 3.0f)
        context.dataStore.edit { it[Keys.PLAYBACK_SPEED] = clamped }
    }

    suspend fun setRememberSpeed(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMEMBER_SPEED] = enabled }
    }

    suspend fun setAutoBackup(enabled: Boolean, folder: String?) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_BACKUP] = enabled
            if (folder != null) prefs[Keys.AUTO_BACKUP_FOLDER] = folder
        }
    }

    suspend fun setLastAutoBackup(at: Long) {
        context.dataStore.edit { it[Keys.LAST_AUTO_BACKUP] = at }
    }

    /**
     * User-facing settings for a backup file. Device-specific values (block counters, the backup
     * folder permission) are not included.
     */
    fun toBackupJson(p: ShieldPreferencesState): JSONObject = JSONObject()
        .put("themeMode", p.themeMode)
        .put("adBlockEnabled", p.adBlockEnabled)
        .put("sponsorSkipEnabled", p.sponsorSkipEnabled)
        .put("backgroundPlayEnabled", p.backgroundPlayEnabled)
        .put("autoPipOnLeave", p.autoPipOnLeave)
        .put("playbackSpeed", p.playbackSpeed.toDouble())
        .put("rememberSpeedAcrossVideos", p.rememberSpeedAcrossVideos)
        .put("historyPaused", p.historyPaused)
        .put("autoplayEnabled", p.autoplayEnabled)
        .put("hideShorts", p.hideShorts)
        .put("originalAudio", p.originalAudio)
        .put("qualityWifi", p.qualityWifi.key)
        .put("qualityMobile", p.qualityMobile.key)
        .put("showStartTime", p.showStartTime)
        .put("askEnabled", p.askEnabled)
        .put("askLanguage", p.askLanguage)
        .put("updateChecks", p.updateChecks)
        .put("nightlyUpdates", p.nightlyUpdates)
        .put("syncServerUrl", p.syncServerUrl)
        .put("smartSizeMb", p.smartSizeMb)
        .put("upNextCacheEnabled", p.upNextCacheEnabled)
        .put("stillWatchingMinutes", p.stillWatchingMinutes)
        .put("starredChannels", JSONArray(p.starredChannels.sorted()))

    /** Applies settings from a backup; keys missing from the file are left unchanged. */
    suspend fun restoreFromBackup(json: JSONObject) {
        context.dataStore.edit { prefs ->
            fun bool(name: String, key: Preferences.Key<Boolean>) {
                if (json.has(name)) prefs[key] = json.optBoolean(name)
            }
            // Backups made before the theme setting have the old switch ("darkMode").
            when {
                json.has("themeMode") -> prefs[Keys.THEME_MODE] = ThemeMode.of(json.optString("themeMode"))
                json.has("darkMode") -> prefs[Keys.THEME_MODE] = if (json.optBoolean("darkMode")) ThemeMode.DARK else ThemeMode.LIGHT
            }
            bool("adBlockEnabled", Keys.ADBLOCK_ENABLED)
            bool("sponsorSkipEnabled", Keys.SPONSOR_SKIP)
            bool("backgroundPlayEnabled", Keys.BACKGROUND_PLAY)
            bool("autoPipOnLeave", Keys.AUTO_PIP)
            bool("rememberSpeedAcrossVideos", Keys.REMEMBER_SPEED)
            bool("historyPaused", Keys.HISTORY_PAUSED)
            bool("autoplayEnabled", Keys.AUTOPLAY)
            bool("hideShorts", Keys.HIDE_SHORTS)
            bool("originalAudio", Keys.ORIGINAL_AUDIO)
            bool("showStartTime", Keys.SHOW_START_TIME)
            bool("askEnabled", Keys.ASK_ENABLED)
            bool("updateChecks", Keys.UPDATE_CHECKS)
            bool("nightlyUpdates", Keys.NIGHTLY_UPDATES)
            if (json.has("askLanguage")) prefs[Keys.ASK_LANGUAGE] = AskPrompts.language(json.optString("askLanguage"))
            // Only an address: a backup from a phone that used the build's own keeps the one set here.
            json.optString("syncServerUrl").trim().takeIf { it.isNotEmpty() }?.let { prefs[Keys.SYNC_SERVER_URL] = it }
            bool("upNextCacheEnabled", Keys.UP_NEXT_CACHE)
            // A value edited by hand, or one not offered there, becomes Auto.
            if (json.has("qualityWifi")) prefs[Keys.QUALITY_WIFI] = VideoQuality.ofWifi(json.optString("qualityWifi")).key
            if (json.has("qualityMobile")) prefs[Keys.QUALITY_MOBILE] = VideoQuality.ofMobile(json.optString("qualityMobile")).key
            fun int(name: String, key: Preferences.Key<Int>) {
                if (json.has(name)) prefs[key] = json.optInt(name)
            }
            int("smartSizeMb", Keys.SMART_SIZE_MB)
            // A file edited by hand: a few minutes would ask all the time, so off or at least 15.
            if (json.has("stillWatchingMinutes")) {
                prefs[Keys.STILL_WATCHING_MIN] = SleepRule.clampStillWatching(json.optInt("stillWatchingMinutes"))
            }
            // Older backups may carry downloadVideoQuality / downloadMusicQuality: ignored (every download asks).
            // "uploadAlertsEnabled" is never read: alerts need this phone's notification permission,
            // so only the switch turns them on (a backup's starred channels come back, alerts stay off).
            json.optJSONArray("starredChannels")?.let { array ->
                prefs[Keys.STARRED_CHANNELS] = (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }.toSet()
            }
            if (json.has("playbackSpeed")) {
                prefs[Keys.PLAYBACK_SPEED] = json.optDouble("playbackSpeed", 1.0).toFloat().coerceIn(0.25f, 3.0f)
            }
        }
    }

    suspend fun setAutoplay(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTOPLAY] = enabled }
    }

    suspend fun setHideShorts(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HIDE_SHORTS] = enabled }
    }

    suspend fun setOriginalAudio(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ORIGINAL_AUDIO] = enabled }
    }

    /**
     * "Video quality" on Wi-Fi ([wifi] true) or on mobile data. A choice that is not offered
     * there (144p on Wi-Fi) is stored as Auto.
     */
    suspend fun setVideoQuality(wifi: Boolean, quality: VideoQuality) {
        context.dataStore.edit {
            if (wifi) it[Keys.QUALITY_WIFI] = VideoQuality.ofWifi(quality.key).key
            else it[Keys.QUALITY_MOBILE] = VideoQuality.ofMobile(quality.key).key
        }
    }

    suspend fun setUpdateChecks(enabled: Boolean) {
        context.dataStore.edit { it[Keys.UPDATE_CHECKS] = enabled }
    }

    suspend fun setNightlyUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NIGHTLY_UPDATES] = enabled }
    }

    /** Library sync's post box address; blank = the build's own. */
    suspend fun setSyncServerUrl(url: String) {
        context.dataStore.edit { it[Keys.SYNC_SERVER_URL] = url.trim() }
    }

    /** The language Ask writes in (one of [AskPrompts.LANGUAGES]). */
    suspend fun setAskLanguage(name: String) {
        context.dataStore.edit { it[Keys.ASK_LANGUAGE] = AskPrompts.language(name) }
    }

    /** "Still watching?" after [minutes] without a touch; 0 = off. */
    suspend fun setStillWatching(minutes: Int) {
        context.dataStore.edit { it[Keys.STILL_WATCHING_MIN] = SleepRule.clampStillWatching(minutes) }
    }

    suspend fun setUpNextCache(enabled: Boolean) {
        context.dataStore.edit { it[Keys.UP_NEXT_CACHE] = enabled }
    }

    suspend fun setSmartSize(mb: Int) {
        context.dataStore.edit { it[Keys.SMART_SIZE_MB] = mb.coerceAtLeast(0) }
    }

    suspend fun setSmartResult(at: Long, summary: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_SMART_REFRESH] = at
            prefs[Keys.SMART_SUMMARY] = summary
        }
    }

    suspend fun setStarred(channelId: String, starred: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.STARRED_CHANNELS] ?: emptySet()
            prefs[Keys.STARRED_CHANNELS] = if (starred) current + channelId else current - channelId
        }
    }

    /** On stores this installation's id ([InstallId]), so a copy of the settings elsewhere stays off. */
    suspend fun setUploadAlerts(enabled: Boolean) {
        val id = if (enabled) withContext(Dispatchers.IO) { installId.get() } else null
        context.dataStore.edit { if (id != null) it[Keys.UPLOAD_ALERTS] = id else it.remove(Keys.UPLOAD_ALERTS) }
    }

    suspend fun setShowStartTime(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_START_TIME] = enabled }
    }

    /**
     * Deletes the values of settings that no longer exist: "Allow inspection over USB" (a
     * temporary Diagnostics switch, December 2026, used to find why captions failed on a phone)
     * and the remembered download qualities (removed 24 Dec 2026: every download asks).
     */
    suspend fun dropRemovedSettings() {
        context.dataStore.edit {
            it.remove(Keys.REMOVED_USB_INSPECTION)
            it.remove(Keys.REMOVED_DOWNLOAD_VIDEO_QUALITY)
            it.remove(Keys.REMOVED_DOWNLOAD_MUSIC_QUALITY)
        }
    }

    suspend fun setAskEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ASK_ENABLED] = enabled }
    }

    suspend fun setHistoryPaused(paused: Boolean) {
        context.dataStore.edit { it[Keys.HISTORY_PAUSED] = paused }
    }

    /** Adds counts accumulated in memory; called in batches to avoid a disk write per event. */
    suspend fun addBlockedCounts(ads: Long, requests: Long) {
        if (ads == 0L && requests == 0L) return
        context.dataStore.edit { prefs ->
            prefs[Keys.ADS_BLOCKED] = (prefs[Keys.ADS_BLOCKED] ?: 0L) + ads
            prefs[Keys.REQUESTS_BLOCKED] = (prefs[Keys.REQUESTS_BLOCKED] ?: 0L) + requests
        }
    }

    suspend fun resetBlockedCounts() {
        context.dataStore.edit { prefs ->
            prefs[Keys.ADS_BLOCKED] = 0L
            prefs[Keys.REQUESTS_BLOCKED] = 0L
        }
    }
}
