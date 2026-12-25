package com.example.imports

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * NewPipe's database (`newpipe.db`, alone or in its `NewPipeData-….zip` backup). Tubular (the
 * same tables, database version 10) and PipePipe (902; `plugin_services`, `is_paid`, playlists
 * with `thumbnail_url`) keep the columns read here unchanged, so one reader serves all three.
 * Only columns every version since 2019 has are read (playlists are ordered by `display_index`
 * when there is one); a missing table is skipped, and a part that cannot be read is counted
 * without losing the others.
 *
 * - `subscriptions`: YouTube (`service_id` 0) channels with a `/channel/UC…` address; `/user/` and
 *   `/@` addresses are looked up on YouTube when the import runs ([ChannelLookup]); other sites
 *   are counted.
 * - `streams` + `stream_history` (one row per viewing time, `repeat_count` plays) +
 *   `stream_state` (`progress_time` in ms) → watched videos with first and last time, plays and
 *   the position; NewPipe's own "finished" rule (within 60 s of the end and past 3/4) → watched.
 * - `playlists` + `playlist_stream_join` (ordered by `join_index`) → playlists;
 *   `remote_playlists` (bookmarked YouTube playlists) are counted, not imported (owner's choice).
 * - `search_history` → searches.
 */
internal object NewPipeDbImport {
    private val AUDIO_TYPES = setOf("AUDIO_STREAM", "AUDIO_LIVE_STREAM", "POST_LIVE_AUDIO_STREAM")

    fun read(file: File, sink: ImportSink) {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        try {
            val tables = HashSet<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c -> while (c.moveToNext()) tables += c.getString(0) }
            if ("streams" !in tables && "subscriptions" !in tables) {
                sink.add(ImportItem.Skip(SkipReason.UNREADABLE))
                return
            }
            sink.add(ImportItem.From(if ("plugin_services" in tables) ImportSource.PIPEPIPE else ImportSource.NEWPIPE))
            // Each part on its own: a part an older or newer version keeps differently is lost
            // alone, not with the parts after it (what it sent before failing stays).
            var failed = 0
            fun part(present: Boolean, read: () -> Unit) {
                if (!present) return
                try {
                    read()
                } catch (e: Exception) {
                    failed++
                }
            }
            part("subscriptions" in tables) { subscriptions(db, sink) }
            part("streams" in tables && "stream_history" in tables) { history(db, sink, "stream_state" in tables) }
            part("streams" in tables && "playlists" in tables && "playlist_stream_join" in tables) { playlists(db, sink) }
            part("remote_playlists" in tables) {
                val n = db.rawQuery("SELECT COUNT(*) FROM remote_playlists", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (n > 0) sink.add(ImportItem.Skip(SkipReason.BOOKMARKED_PLAYLIST, n))
            }
            part("search_history" in tables) { searches(db, sink) }
            if (failed > 0) sink.add(ImportItem.Skip(SkipReason.UNREADABLE_PART, failed))
        } finally {
            db.close()
        }
    }

    private fun subscriptions(db: SQLiteDatabase, sink: ImportSink) {
        db.rawQuery("SELECT service_id, url, name FROM subscriptions ORDER BY uid", null).use { c ->
            while (c.moveToNext()) {
                if (c.getInt(0) != 0) {
                    sink.add(ImportItem.Skip(SkipReason.OTHER_SITE))
                    continue
                }
                sink.add(subscription(c.str(1), c.str(2)))
            }
        }
    }

    /**
     * A YouTube subscription from its address: a `/channel/UC…` one directly, a `/user/` or `/@`
     * one to be looked up when the import runs ([ChannelLookup]); anything else is counted.
     */
    fun subscription(url: String, name: String): ImportItem {
        YouTubeRefs.channelId(url)?.let { return ImportItem.Subscription(it, name) }
        YouTubeRefs.channelAddress(url)?.let { return ImportItem.ChannelByAddress(it, name) }
        return ImportItem.Skip(SkipReason.CHANNEL_WITHOUT_ID)
    }

    private fun history(db: SQLiteDatabase, sink: ImportSink, hasState: Boolean) {
        val state = if (hasState) "st.progress_time" else "NULL"
        val join = if (hasState) "LEFT JOIN stream_state st ON st.stream_id = h.stream_id" else ""
        db.rawQuery(
            """
            SELECT s.service_id, s.url, s.title, s.stream_type, s.duration, s.uploader, s.uploader_url,
                   h.first_at, h.last_at, h.plays, $state
            FROM (SELECT stream_id, MIN(access_date) AS first_at, MAX(access_date) AS last_at, SUM(repeat_count) AS plays
                  FROM stream_history GROUP BY stream_id) h
            JOIN streams s ON s.uid = h.stream_id
            $join
            ORDER BY h.last_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                if (c.getInt(0) != 0) {
                    sink.add(ImportItem.Skip(SkipReason.OTHER_SITE))
                    continue
                }
                val ref = YouTubeRefs.classify(c.str(1)) as? YouTubeRef.Video ?: continue
                val duration = c.getLong(4).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                val progressMs = if (c.isNull(10)) -1L else c.getLong(10)
                val finished = progressMs >= 0 && duration > 0 &&
                    progressMs >= (duration - 60) * 1000L && progressMs >= duration * 750L
                sink.add(
                    ImportItem.Watch(
                        videoId = ref.id,
                        title = c.str(2),
                        channelId = YouTubeRefs.channelId(c.str(6)).orEmpty(),
                        channelName = c.str(5),
                        durationSec = duration,
                        time = c.getLong(8),
                        firstTime = c.getLong(7),
                        count = c.getInt(9).coerceAtLeast(1),
                        music = c.str(3) in AUDIO_TYPES,
                        short = ref.short,
                        positionSec = if (progressMs >= 0) (progressMs / 1000).toInt() else -1,
                        finished = finished
                    )
                )
            }
        }
    }

    private fun playlists(db: SQLiteDatabase, sink: ImportSink) {
        // display_index came with NewPipe's database version 9 (2023): older backups have none.
        val order = if (columns(db, "playlists").contains("display_index")) "p.display_index, p.uid" else "p.uid"
        db.rawQuery(
            """
            SELECT p.uid, p.name, s.service_id, s.url, s.title, s.stream_type, s.duration, s.uploader, s.uploader_url
            FROM playlists p
            LEFT JOIN playlist_stream_join j ON j.playlist_id = p.uid
            LEFT JOIN streams s ON s.uid = j.stream_id
            ORDER BY $order, j.join_index
            """.trimIndent(),
            null
        ).use { c ->
            var current = Long.MIN_VALUE
            var name = ""
            while (c.moveToNext()) {
                val uid = c.getLong(0)
                if (uid != current) {
                    current = uid
                    name = c.str(1).ifBlank { "Playlist" }
                    sink.add(ImportItem.Playlist(name, null))
                }
                if (c.isNull(3)) continue
                if (c.getInt(2) != 0) {
                    sink.add(ImportItem.Skip(SkipReason.OTHER_SITE))
                    continue
                }
                val ref = YouTubeRefs.classify(c.str(3)) as? YouTubeRef.Video ?: continue
                sink.add(
                    ImportItem.PlaylistEntry(
                        name, null, ref.id, c.str(4), YouTubeRefs.channelId(c.str(8)).orEmpty(), c.str(7),
                        c.getLong(6).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), music = c.str(5) in AUDIO_TYPES
                    )
                )
            }
        }
    }

    private fun searches(db: SQLiteDatabase, sink: ImportSink) {
        db.rawQuery("SELECT search, creation_date FROM search_history WHERE service_id = 0 ORDER BY creation_date DESC", null).use { c ->
            while (c.moveToNext()) {
                val q = c.str(0).trim()
                if (q.isNotEmpty()) sink.add(ImportItem.Search(q, if (c.isNull(1)) 0L else c.getLong(1)))
            }
        }
    }

    private fun columns(db: SQLiteDatabase, table: String): Set<String> =
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
            val name = c.getColumnIndex("name")
            buildSet { while (c.moveToNext()) add(c.getString(name)) }
        }

    private fun Cursor.str(i: Int): String = if (isNull(i)) "" else getString(i).orEmpty()
}
