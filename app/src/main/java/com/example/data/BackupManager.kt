package com.example.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.room.withTransaction
import com.example.sync.SyncRecorder
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import android.util.JsonWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What a backup file contains, shown before importing it. */
data class BackupSummary(
    val exportedAt: Long,
    val device: String,
    val subscriptions: Int,
    val playlists: Int,
    val playlistItems: Int,
    val history: Int,
    val searches: Int,
    val bookmarks: Int
)

enum class ImportMode { MERGE, REPLACE }

/**
 * Exports / imports everything the app knows about the user as one JSON file, so a new phone (or
 * a reinstall) can pick up where the old one left off without any account. Downloads and the
 * smart-download listening log stay on the device.
 *
 * Format 1:
 * ```
 * { "app": "StreamShield", "format": 1, "exportedAt": ms, "device": "...",
 *   "preferences": {...}, "subscriptions": [...], "videos": [...], "history": [...],
 *   "playlists": [{ "name", "kind", "builtIn", "createdAt", "items": [videoId, ...] }],
 *   "feedback": [...], "searches": [...], "bookmarks": [...] }
 * ```
 * A history row of local history (imported history kept out of sync, [WatchEntryEntity.localOnly])
 * carries `"localOnly": true` (December 2026; absent otherwise, and ignored by older versions).
 * Files written since playlists' kinds follow the surface they were made from carry
 * `"playlistKindsBySurface": true` ([KINDS_BY_SURFACE]); an older file's MUSIC playlists came from
 * a music video's `isMusic` and are restored as YouTube playlists ([LegacyPlaylistKinds]).
 */
class BackupManager(
    private val db: StreamShieldDatabase,
    private val prefs: UserPreferencesRepository,
    private val now: () -> Long = System::currentTimeMillis
) {
    /** Library sync: imports write the tables directly, so it compares the library before and after. */
    private var sync: SyncRecorder = SyncRecorder.None

    /** With library sync: `BackupManager(db, prefs, engine.recorder)`. */
    constructor(
        db: StreamShieldDatabase,
        prefs: UserPreferencesRepository,
        sync: SyncRecorder,
        now: () -> Long = System::currentTimeMillis
    ) : this(db, prefs, now) {
        this.sync = sync
    }

    private val dao = db.libraryDao()
    private val library = LibraryRepository(dao, now)

    /** The backup as text (tests; the app writes it to a file with [export] to a stream). */
    suspend fun export(): String {
        val out = java.io.ByteArrayOutputStream()
        export(out)
        return out.toString("UTF-8")
    }

    /**
     * Writes the backup to [out] as it goes (android.util.JsonWriter), table by table: a library
     * with tens of thousands of watched videos (an import) is never built as one JSON tree and
     * string in memory, which took several times the file's size. Same format as before.
     * Returns what was written (the banner after Export names it).
     */
    suspend fun export(out: OutputStream): BackupSummary {
        val w = JsonWriter(OutputStreamWriter(out, Charsets.UTF_8).buffered(64 * 1024))
        val exportedAt = now()
        val device = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        w.beginObject()
        w.name("app").value(APP_WRITTEN)
        w.name("format").value(FORMAT.toLong())
        // Playlists' kinds follow the surface they were made from (LegacyPlaylistKinds).
        w.name(KINDS_BY_SURFACE).value(true)
        w.name("exportedAt").value(exportedAt)
        w.name("device").value(device)
        w.name("preferences")
        writeJson(w, prefs.toBackupJson(prefs.preferencesFlow.first()))

        w.name("subscriptions").beginArray()
        val subscriptions = dao.allSubscriptions()
        subscriptions.forEach {
            w.beginObject().name("channelId").value(it.channelId).name("name").value(it.name).name("subscribedAt").value(it.subscribedAt).endObject()
        }
        w.endArray()
        w.name("videos").beginArray()
        dao.allVideos().forEach {
            w.beginObject().name("videoId").value(it.videoId).name("title").value(it.title).name("channelId").value(it.channelId)
                .name("channelName").value(it.channelName).name("durationSec").value(it.durationSec.toLong()).name("viewCount").value(it.viewCount)
                .name("isMusic").value(it.isMusic).name("updatedAt").value(it.updatedAt)
            if (it.isShort) w.name("isShort").value(true)
            w.endObject()
        }
        w.endArray()
        w.name("history").beginArray()
        val history = dao.allWatchEntries()
        history.forEach {
            w.beginObject().name("videoId").value(it.videoId).name("positionSec").value(it.positionSec.toLong()).name("durationSec").value(it.durationSec.toLong())
                .name("watchedFraction").value(it.watchedFraction.toDouble()).name("firstWatchedAt").value(it.firstWatchedAt)
                .name("lastWatchedAt").value(it.lastWatchedAt).name("playCount").value(it.playCount.toLong()).name("isMusic").value(it.isMusic)
            // Local history (written only for it; older apps ignore it and restore the row as an ordinary one).
            if (it.localOnly) w.name("localOnly").value(true)
            w.endObject()
        }
        w.endArray()
        val items = dao.allPlaylistItems().groupBy { it.playlistId }
        w.name("playlists").beginArray()
        val playlists = dao.allPlaylists()
        playlists.forEach { p ->
            w.beginObject().name("name").value(p.name).name("kind").value(p.kind)
            w.name("builtIn")
            if (p.builtIn == null) w.nullValue() else w.value(p.builtIn)
            w.name("createdAt").value(p.createdAt)
            w.name("items").beginArray()
            items[p.id].orEmpty().sortedBy { it.position }.forEach { w.value(it.videoId) }
            w.endArray().endObject()
        }
        w.endArray()
        w.name("feedback").beginArray()
        dao.allFeedback().forEach {
            w.beginObject().name("targetId").value(it.targetId).name("type").value(it.type).name("targetType").value(it.targetType).name("at").value(it.at).endObject()
        }
        w.endArray()
        w.name("searches").beginArray()
        val searches = dao.allSearches()
        searches.forEach { w.beginObject().name("query").value(it.query).name("lastUsedAt").value(it.lastUsedAt).endObject() }
        w.endArray()
        w.name("bookmarks").beginArray()
        val bookmarks = db.bookmarkDao().allBookmarks()
        bookmarks.forEach {
            w.beginObject().name("title").value(it.title).name("url").value(it.url).name("category").value(it.category).name("createdAt").value(it.createdAt).endObject()
        }
        w.endArray()
        w.endObject()
        w.flush()
        return BackupSummary(
            exportedAt = exportedAt,
            device = device,
            subscriptions = subscriptions.size,
            playlists = playlists.size,
            playlistItems = playlists.sumOf { items[it.id]?.size ?: 0 },
            history = history.size,
            searches = searches.size,
            bookmarks = bookmarks.size
        )
    }

    /** A small org.json value (the preferences) written through [w]. */
    private fun writeJson(w: JsonWriter, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> w.nullValue()
            is JSONObject -> {
                w.beginObject()
                for (key in value.keys()) {
                    w.name(key)
                    writeJson(w, value.opt(key))
                }
                w.endObject()
            }
            is JSONArray -> {
                w.beginArray()
                for (i in 0 until value.length()) writeJson(w, value.opt(i))
                w.endArray()
            }
            is Boolean -> w.value(value)
            is Int, is Long, is Short, is Byte -> w.value((value as Number).toLong())
            is Number -> w.value(value)
            else -> w.value(value.toString())
        }
    }

    /** Parses a backup file; throws IllegalArgumentException if it is not one. */
    fun summarize(text: String): BackupSummary {
        val root = parse(text)
        val playlists = root.optJSONArray("playlists") ?: JSONArray()
        var itemCount = 0
        for (i in 0 until playlists.length()) itemCount += playlists.optJSONObject(i)?.optJSONArray("items")?.length() ?: 0
        return BackupSummary(
            exportedAt = root.optLong("exportedAt"),
            device = root.optString("device"),
            subscriptions = root.optJSONArray("subscriptions")?.length() ?: 0,
            playlists = playlists.length(),
            playlistItems = itemCount,
            history = root.optJSONArray("history")?.length() ?: 0,
            searches = root.optJSONArray("searches")?.length() ?: 0,
            bookmarks = root.optJSONArray("bookmarks")?.length() ?: 0
        )
    }

    suspend fun import(text: String, mode: ImportMode) {
        val root = parse(text)
        root.optJSONObject("preferences")?.let { prefs.restoreFromBackup(it) }
        // One transaction: an interrupted import leaves the library as it was, and is much faster.
        sync.recordingAllChanges { db.withTransaction { importLibrary(root, mode) } }
    }

    private suspend fun importLibrary(root: JSONObject, mode: ImportMode) {
        if (mode == ImportMode.REPLACE) {
            dao.clearLibrary()
            db.bookmarkDao().clearBookmarks()
        }
        library.ensureBuiltInPlaylists()

        // Subscriptions (existing ones are kept as they are).
        val subs = root.optJSONArray("subscriptions").objects().mapNotNull { o ->
            val id = o.optString("channelId")
            if (!LibraryRepository.CHANNEL_ID.matches(id)) null
            else SubscriptionEntity(id, o.optString("name"), o.optLong("subscribedAt", now()), 0L, stale = false)
        }
        dao.insertSubscriptions(subs)

        // Video metadata: known values win over empty ones.
        val videos = root.optJSONArray("videos").objects().mapNotNull { o ->
            val id = o.optString("videoId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val incoming = VideoEntity(
                id, o.optString("title"), o.optString("channelId"), o.optString("channelName"),
                o.optInt("durationSec"), o.optLong("viewCount"), o.optBoolean("isMusic"), o.optLong("updatedAt", now()),
                // Backups from before Shorts were marked have none: not known to be one.
                isShort = o.optBoolean("isShort")
            )
            val old = dao.getVideo(id)
            if (old == null) incoming else VideoEntity(
                id,
                incoming.title.ifBlank { old.title },
                incoming.channelId.ifBlank { old.channelId },
                incoming.channelName.ifBlank { old.channelName },
                if (incoming.durationSec > 0) incoming.durationSec else old.durationSec,
                maxOf(incoming.viewCount, old.viewCount),
                incoming.isMusic || old.isMusic,
                maxOf(incoming.updatedAt, old.updatedAt),
                incoming.isShort || old.isShort
            )
        }
        dao.upsertVideos(videos)

        // History: furthest point and most recent position win.
        val pairs = root.optJSONArray("history").objects().mapNotNull { o ->
            val id = o.optString("videoId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val incoming = WatchEntryEntity(
                id, o.optInt("positionSec"), o.optInt("durationSec"), o.optDouble("watchedFraction", 0.0).toFloat(),
                o.optLong("firstWatchedAt"), o.optLong("lastWatchedAt"), o.optInt("playCount", 1), o.optBoolean("isMusic"),
                localOnly = o.optBoolean("localOnly")
            )
            dao.getWatchEntry(id) to incoming
        }
        // Local history keeps its mark (the file says which rows were), unless this phone holds
        // a sync version of the video: a local row never has one (WatchEntryEntity.localOnly).
        val versioned = HashSet<String>()
        pairs.filter { it.first == null && it.second.localOnly }.map { it.second.videoId }.chunked(500).forEach {
            versioned += dao.versionedWatchIdsAmong(it)
        }
        // A local row written here keeps the time a version written now would carry (0 without sync).
        val since = if (pairs.any { it.second.localOnly || it.first?.localOnly == true }) sync.localHistoryVersion() else 0L
        val history = pairs.map { (old, incoming) ->
            mergeWatch(old, if (incoming.localOnly && incoming.videoId in versioned) incoming.copy(localOnly = false) else incoming, since)
        }
        dao.upsertWatchEntries(history)

        // Playlists: built-in lists map onto this phone's; others match by name and kind.
        val existing = dao.allPlaylists()
        val kindsBySurface = root.optBoolean(KINDS_BY_SURFACE)
        root.optJSONArray("playlists").objects().forEach { o ->
            val builtIn = if (o.isNull("builtIn")) null else o.optString("builtIn").takeIf { it.isNotBlank() }
            val name = o.optString("name").ifBlank { "Playlist" }
            // A file from before kinds followed the surface (no marker) has no YouTube Music
            // playlists: its MUSIC ones came from a music video's isMusic (LegacyPlaylistKinds).
            val kind = o.optString("kind").ifBlank { PlaylistKind.VIDEO.name }
                .let { if (builtIn == null && !kindsBySurface && it == PlaylistKind.MUSIC.name) PlaylistKind.VIDEO.name else it }
            val targetId = when {
                builtIn != null -> dao.getBuiltInPlaylist(builtIn)?.id
                else -> existing.firstOrNull { it.builtIn == null && it.name == name && it.kind == kind }?.id
                    ?: dao.insertPlaylist(PlaylistEntity(name = name, kind = kind, builtIn = null, createdAt = o.optLong("createdAt", now())))
            } ?: return@forEach
            val ids = o.optJSONArray("items") ?: JSONArray()
            for (i in 0 until ids.length()) {
                val videoId = ids.optString(i)
                if (videoId.isNotBlank()) dao.appendToPlaylist(targetId, videoId, now())
            }
        }

        root.optJSONArray("feedback").objects().forEach { o ->
            val target = o.optString("targetId")
            val type = o.optString("type")
            if (target.isNotBlank() && type.isNotBlank()) {
                dao.insertFeedback(FeedbackEntity(target, type, o.optString("targetType"), o.optLong("at", now())))
            }
        }
        val searches = dao.allSearches().associateBy { it.query }
        root.optJSONArray("searches").objects().forEach { o ->
            val q = o.optString("query")
            val at = o.optLong("lastUsedAt")
            if (q.isNotBlank() && at > (searches[q]?.lastUsedAt ?: -1L)) dao.upsertSearch(SearchHistoryEntity(q, at))
        }
        val bookmarkUrls = db.bookmarkDao().allBookmarks().mapTo(HashSet()) { it.url }
        root.optJSONArray("bookmarks").objects().forEach { o ->
            val url = o.optString("url")
            if (url.isNotBlank() && bookmarkUrls.add(url)) {
                db.bookmarkDao().insertBookmark(
                    BookmarkEntity(title = o.optString("title"), url = url, category = o.optString("category"), createdAt = o.optLong("createdAt", now()))
                )
            }
        }
    }

    /**
     * A restored row merged into this phone's. A row this phone has as local history stays so
     * unless the file brings a newer viewing that is not local history (then it is an ordinary
     * row, recorded, as an import makes local history ordinary that it brings into the last 90
     * days); an ordinary row stays ordinary. A local row written here gets [since] as its
     * [WatchEntryEntity.localSince] (one that does not change keeps its own).
     */
    private fun mergeWatch(old: WatchEntryEntity?, new: WatchEntryEntity, since: Long): WatchEntryEntity {
        if (old == null) return if (new.localOnly) new.copy(localSince = since) else new
        val newer = if (new.lastWatchedAt >= old.lastWatchedAt) new else old
        val local = old.localOnly && (new.localOnly || new.lastWatchedAt <= old.lastWatchedAt)
        val merged = WatchEntryEntity(
            videoId = old.videoId,
            positionSec = newer.positionSec,
            durationSec = if (newer.durationSec > 0) newer.durationSec else maxOf(old.durationSec, new.durationSec),
            watchedFraction = maxOf(old.watchedFraction, new.watchedFraction),
            firstWatchedAt = listOf(old.firstWatchedAt, new.firstWatchedAt).filter { it > 0 }.minOrNull() ?: 0L,
            lastWatchedAt = maxOf(old.lastWatchedAt, new.lastWatchedAt),
            playCount = maxOf(old.playCount, new.playCount),
            isMusic = old.isMusic || new.isMusic,
            localOnly = local,
            localSince = if (local) old.localSince else 0L
        )
        return if (local && merged != old) merged.copy(localSince = maxOf(old.localSince, since)) else merged
    }

    private fun parse(text: String): JSONObject {
        val root = try { JSONObject(text) } catch (e: Exception) { throw IllegalArgumentException(NOT_A_BACKUP) }
        if (root.optString("app") !in APP_NAMES) throw IllegalArgumentException(NOT_A_BACKUP)
        if (root.optInt("format") > FORMAT) throw IllegalArgumentException("Backup is from a newer version of the app")
        return root
    }

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }

    companion object {
        const val FORMAT = 1
        /**
         * The backup's `"app"` value: still the app's old name, StreamShield (the app is called
         * FTATube since 26 Dec 2026). Older versions on other phones accept only this value, so
         * every version keeps writing it.
         */
        const val APP_WRITTEN = "StreamShield"
        /** `"app"` values a restore and the Import accept: the old name, and the new one in case a later version writes it. */
        val APP_NAMES = setOf("StreamShield", "FTATube")
        const val NOT_A_BACKUP = "Not an FTATube backup file"
        /**
         * Top-level `true` in files written since playlists' kinds follow the surface they were
         * made from (December 2026). Without it a playlist's MUSIC is restored as VIDEO.
         */
        const val KINDS_BY_SURFACE = "playlistKindsBySurface"

        fun defaultFileName(now: Long = System.currentTimeMillis()): String =
            "ftatube-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now)) + ".json"
    }
}

/** Writes backups into a folder the user picked once (Storage Access Framework document tree). */
object BackupFolder {
    private const val AUTO_PREFIX = "streamshield-auto-"
    /** Automatic backups kept in the folder (Settings says so). */
    const val KEEP = 7

    /** Human-readable folder name for a tree URI, e.g. "Documents/Backups". */
    fun displayName(treeUri: String): String = try {
        DocumentsContract.getTreeDocumentId(Uri.parse(treeUri)).substringAfter(':').ifBlank { "Selected folder" }
    } catch (_: Exception) {
        "Selected folder"
    }

    /** Writes today's automatic backup and keeps only the newest [KEEP] automatic ones. */
    suspend fun writeAutoBackup(context: Context, treeUri: String, write: suspend (OutputStream) -> Unit, now: Long = System.currentTimeMillis()): Boolean {
        val tree = Uri.parse(treeUri)
        val resolver = context.contentResolver
        return try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val name = AUTO_PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(now)) + ".json"
            val doc = DocumentsContract.createDocument(resolver, parent, "application/json", name) ?: return false
            resolver.openOutputStream(doc, "wt")?.use { write(it) } ?: return false
            pruneOldAutoBackups(context, tree)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun pruneOldAutoBackups(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = ArrayList<Pair<String, String>>() // documentId, name
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.startsWith(AUTO_PREFIX)) found += c.getString(0) to name
            }
        }
        // Names sort chronologically; only this app's own automatic backups are ever removed.
        found.sortedByDescending { it.second }.drop(KEEP).forEach { (docId, _) ->
            try {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, docId))
            } catch (_: Exception) {
            }
        }
    }
}
