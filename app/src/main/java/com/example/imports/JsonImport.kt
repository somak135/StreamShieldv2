package com.example.imports

import android.util.JsonReader
import android.util.JsonToken
import com.example.data.BackupManager
import com.example.data.BuiltInPlaylist
import com.example.data.SubscriptionFeedClient
import java.io.Reader

/**
 * JSON files, read with a streaming reader: one array element or one small object at a time,
 * never the whole file.
 *
 * - Arrays (`[`): Google Takeout's watch-history.json and search-history.json (activity rows),
 *   its subscriptions.json (YouTube Data API style, also FreeTube's "YouTube" export), its old
 *   likes.json and the old (2016) history format (`snippet` + `contentDetails`), and FreeTube's
 *   old playlist export. Each element is recognised by its own fields.
 * - Objects (`{`): NewPipe's subscriptions export, a LibreTube (or Piped) backup, a StreamShield
 *   backup, and FreeTube's `.db` files, which are NeDB: one JSON document per line, appended on
 *   every change; a later line with the same `_id` replaces an earlier one and
 *   `{"$$deleted":true,"_id":…}` removes it.
 */
internal object JsonImport {

    // ---- arrays ---------------------------------------------------------------------------------

    fun readArray(reader: Reader, name: String, sink: ImportSink) {
        val json = JsonReader(reader).apply { isLenient = true }
        json.beginArray()
        var takeout = false
        val likes = name.contains("like", ignoreCase = true)
        while (json.hasNext()) {
            val o = json.readAny(0) as? Map<*, *> ?: continue
            when {
                o.containsKey("titleUrl") || (o.containsKey("header") && o.containsKey("time")) || o.containsKey("activityControls") -> {
                    if (!takeout) { takeout = true; sink.add(ImportItem.From(ImportSource.TAKEOUT)) }
                    activity(o, sink)
                }
                o["snippet"] is Map<*, *> -> {
                    if (!takeout) { takeout = true; sink.add(ImportItem.From(ImportSource.TAKEOUT)) }
                    snippet(o, name, likes, sink)
                }
                o.containsKey("playlistName") -> {
                    sink.add(ImportItem.From(ImportSource.FREETUBE))
                    freeTubePlaylist(o, o.str("_id"), sink)
                }
            }
        }
    }

    /** One Takeout activity row (watch or search history). Rows are told apart by structure, never by their (translated) words. */
    private fun activity(o: Map<*, *>, sink: ImportSink) {
        // "My Activity" exports hold other Google products' rows too (Search, Maps …): not ours,
        // and not counted. Product names are not translated.
        val header = o.str("header")
        if (header.isNotEmpty() && !header.contains("YouTube", ignoreCase = true)) return
        val details = o["details"]
        if (details is List<*> && details.isNotEmpty()) return sink.add(ImportItem.Skip(SkipReason.AD))
        val url = o.str("titleUrl")
        val time = SubscriptionFeedClient.parseIso8601(o.str("time"))
        if (url.isBlank()) return sink.add(ImportItem.Skip(SkipReason.REMOVED))
        when (val ref = YouTubeRefs.classify(url)) {
            is YouTubeRef.Video -> {
                val sub = (o["subtitles"] as? List<*>)?.firstOrNull() as? Map<*, *>
                val channelId = YouTubeRefs.channelId(sub?.str("url")).orEmpty()
                val channelName = sub?.str("name").orEmpty()
                val title = o.str("title")
                // A video removed or made private before the export is named by its address
                // ("Watched https://www.youtube.com/watch?v=…") and has no channel.
                val address = TitleCleaner.namesAddress(title, ref.id)
                if (address && channelId.isBlank() && channelName.isBlank()) return sink.add(ImportItem.Skip(SkipReason.REMOVED))
                sink.add(
                    ImportItem.Watch(
                        videoId = ref.id,
                        title = if (address) "" else title,
                        channelId = channelId,
                        channelName = channelName,
                        time = time,
                        music = ref.music || o.str("header").contains("Music", ignoreCase = true),
                        short = ref.short,
                        wrappedTitle = !address
                    )
                )
            }
            // YouTube Music's searches stay out of Home's (YouTube's) search history.
            is YouTubeRef.Search -> sink.add(
                if (ref.music || header.contains("Music", ignoreCase = true)) ImportItem.Skip(SkipReason.MUSIC_SEARCH)
                else ImportItem.Search(ref.query, time)
            )
            else -> sink.add(ImportItem.Skip(SkipReason.NOT_A_VIDEO))
        }
    }

    /**
     * YouTube Data API style objects (the old, about 2016, format): a subscription, or a video in
     * one of the account's playlists, told apart by the playlist's id: `HL…` (or none, or a file
     * named history) the watch history, `LL…` liked videos, `WL…` Watch later, `UU…` the
     * account's own uploads (not imported), any other a playlist named after its file.
     */
    private fun snippet(o: Map<*, *>, name: String, likes: Boolean, sink: ImportSink) {
        val snippet = o["snippet"] as Map<*, *>
        val resource = snippet["resourceId"] as? Map<*, *>
        val channelId = resource?.str("channelId").orEmpty()
        if (YouTubeRefs.CHANNEL_ID.matches(channelId)) {
            sink.add(ImportItem.Subscription(channelId, snippet.str("title")))
            return
        }
        val videoId = (o["contentDetails"] as? Map<*, *>)?.str("videoId")?.takeIf { it.isNotBlank() }
            ?: resource?.str("videoId").orEmpty()
        if (!YouTubeRefs.VIDEO_ID.matches(videoId)) return
        val playlistId = snippet.str("playlistId")
        if (playlistId.startsWith("UU")) return
        // The Data API's words for a video that is gone (English whatever the account's language).
        val title = snippet.str("title").takeUnless { it == "Deleted video" || it == "Private video" }
        val history = !likes && (playlistId.isEmpty() || playlistId.startsWith("HL") || name.contains("history", ignoreCase = true))
        if (title == null && history) return sink.add(ImportItem.Skip(SkipReason.REMOVED))
        val channelName = snippet.str("videoOwnerChannelTitle")
        val owner = snippet.str("videoOwnerChannelId").takeIf { YouTubeRefs.CHANNEL_ID.matches(it) }.orEmpty()
        if (history) {
            // The old history has no viewing time.
            sink.add(ImportItem.Watch(videoId, title.orEmpty(), owner, channelName))
            return
        }
        val builtIn = when {
            likes || playlistId.startsWith("LL") -> BuiltInPlaylist.LIKED
            playlistId.startsWith("WL") -> BuiltInPlaylist.WATCH_LATER
            else -> null
        }
        val playlist = builtIn?.title
            ?: name.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').trim().ifBlank { "Playlist" }
        sink.add(ImportItem.Playlist(playlist, builtIn?.name))
        sink.add(
            ImportItem.PlaylistEntry(
                playlist, builtIn?.name, videoId, title.orEmpty(), owner, channelName,
                addedAt = SubscriptionFeedClient.parseIso8601(snippet.str("publishedAt"))
            )
        )
    }

    // ---- objects and NeDB lines -----------------------------------------------------------------

    /** Arrays of a top-level object that are read element by element (they can be long). */
    private val STREAMED = setOf(
        "watchHistory", "watchPositions", "subscriptions", "localSubscriptions", "localPlaylists",
        "playlists", "searchHistory", "playlistBookmarks", "videos"
    )

    /** Arrays of a StreamShield backup (and others) that are not needed: skipped, not read into memory. */
    private val SKIPPED = setOf("history", "feedback", "searches", "bookmarks", "preferences", "customInstances", "groups", "channelGroups")

    fun readObjects(reader: Reader, sink: ImportSink) {
        val json = JsonReader(reader).apply { isLenient = true }
        // FreeTube documents by _id (last line wins); emitted at the end.
        val docs = LinkedHashMap<String, List<ImportItem>>()
        var sawLibreTube = false
        var sawNewPipe = false
        while (json.peek() == JsonToken.BEGIN_OBJECT) {
            val top = HashMap<String, Any?>()
            val staged = ArrayList<ImportItem>()
            val videos = ArrayList<Map<*, *>>()
            var libreTube = false
            var newPipe = false
            json.beginObject()
            while (json.hasNext()) {
                val key = json.nextName()
                if (key == "app" && json.peek() == JsonToken.STRING) {
                    val app = json.nextString()
                    top[key] = app
                    if (app in BackupManager.APP_NAMES) {
                        // The app's own backup (written as "StreamShield", the old name) goes to the backup's own import (Merge / Replace).
                        sink.add(ImportItem.OwnBackup)
                        return
                    }
                    continue
                }
                if (json.peek() == JsonToken.BEGIN_ARRAY && (key in STREAMED || key in SKIPPED)) {
                    if (key in SKIPPED) { json.skipValue(); continue }
                    json.beginArray()
                    when (key) {
                        "watchHistory" -> {
                            libreTube = true
                            // LibreTube keeps its history oldest first and without viewing times:
                            // turned round, so the newest comes first (they go to History's bottom in order).
                            val rows = ArrayList<ImportItem.Watch>()
                            while (json.hasNext()) libreTubeWatch(json.readAny(0) as? Map<*, *>)?.let { rows += it }
                            for (i in rows.indices.reversed()) staged += rows[i]
                        }
                        "watchPositions" -> {
                            libreTube = true
                            while (json.hasNext()) {
                                val p = json.readAny(0) as? Map<*, *> ?: continue
                                val id = p.str("videoId")
                                val ms = p.long("position")
                                if (YouTubeRefs.VIDEO_ID.matches(id) && ms > 0) staged += ImportItem.Position(id, (ms / 1000).toInt())
                            }
                        }
                        "subscriptions", "localSubscriptions" -> while (json.hasNext()) {
                            val s = json.readAny(0) as? Map<*, *> ?: continue
                            if (s.containsKey("service_id")) newPipe = true
                            if (s.containsKey("channelId")) libreTube = true
                            subscription(s)?.let { staged += it }
                        }
                        "localPlaylists" -> {
                            libreTube = true
                            while (json.hasNext()) libreTubePlaylist(json.readAny(0) as? Map<*, *>, staged)
                        }
                        "playlists" -> while (json.hasNext()) pipedPlaylist(json.readAny(0) as? Map<*, *>, staged)
                        "searchHistory" -> {
                            libreTube = true
                            while (json.hasNext()) {
                                val q = (json.readAny(0) as? Map<*, *>)?.str("query").orEmpty()
                                if (q.isNotBlank()) staged += ImportItem.Search(q, 0L)
                            }
                        }
                        "playlistBookmarks" -> {
                            libreTube = true
                            var n = 0
                            while (json.hasNext()) { json.skipValue(); n++ }
                            if (n > 0) staged += ImportItem.Skip(SkipReason.BOOKMARKED_PLAYLIST, n)
                        }
                        "videos" -> while (json.hasNext()) (json.readAny(0) as? Map<*, *>)?.let { videos += it }
                    }
                    json.endArray()
                } else {
                    top[key] = json.readAny(0)
                }
            }
            json.endObject()

            val id = top["_id"] as? String
            if (id != null) {
                // A FreeTube (NeDB) document.
                when {
                    top["\$\$deleted"] == true -> docs.remove(id)
                    top.containsKey("\$\$indexCreated") || top.containsKey("\$\$indexRemoved") -> Unit
                    else -> docs.remove(id).also { docs[id] = freeTubeDoc(id, top, staged, videos) }
                }
            } else {
                if (top["format"] == "Piped") libreTube = true
                if (top.containsKey("app_version") || top.containsKey("app_version_int")) newPipe = true
                if (libreTube && !sawLibreTube) { sawLibreTube = true; sink.add(ImportItem.From(ImportSource.LIBRETUBE)) }
                if (newPipe && !libreTube && !sawNewPipe) { sawNewPipe = true; sink.add(ImportItem.From(ImportSource.NEWPIPE)) }
                staged.forEach(sink::add)
            }
            if (json.peek() == JsonToken.END_DOCUMENT) break
        }
        if (docs.isNotEmpty()) {
            sink.add(ImportItem.From(ImportSource.FREETUBE))
            for (items in docs.values) items.forEach(sink::add)
        }
    }

    /**
     * A subscription of NewPipe (`service_id`, `url`), LibreTube (`channelId`) or a FreeTube
     * profile (`id`). A `/user/` or `/@` address is looked up when the import runs ([ChannelLookup]).
     */
    private fun subscription(s: Map<*, *>): ImportItem? {
        if (s.containsKey("service_id")) {
            if ((s["service_id"] as? Number)?.toInt() != 0) return ImportItem.Skip(SkipReason.OTHER_SITE)
            return NewPipeDbImport.subscription(s.str("url"), s.str("name"))
        }
        val id = s.str("channelId").ifBlank { s.str("id") }.ifBlank { YouTubeRefs.channelId(s.str("url")).orEmpty() }
        if (!YouTubeRefs.CHANNEL_ID.matches(id)) {
            if (s.str("channelId").isBlank() && s.str("id").isBlank()) {
                YouTubeRefs.channelAddress(s.str("url"))?.let { return ImportItem.ChannelByAddress(it, s.str("name")) }
            }
            return ImportItem.Skip(SkipReason.CHANNEL_WITHOUT_ID)
        }
        return ImportItem.Subscription(id, s.str("name"))
    }

    private fun libreTubeWatch(o: Map<*, *>?): ImportItem.Watch? {
        o ?: return null
        val id = o.str("videoId")
        if (!YouTubeRefs.VIDEO_ID.matches(id)) return null
        return ImportItem.Watch(
            videoId = id,
            title = o.str("title"),
            channelId = YouTubeRefs.channelId(o.str("uploaderUrl")).orEmpty(),
            channelName = o.str("uploader"),
            durationSec = o.long("duration").toInt().coerceAtLeast(0),
            short = o["isShort"] == true
        )
    }

    private fun libreTubePlaylist(o: Map<*, *>?, out: MutableList<ImportItem>) {
        o ?: return
        val name = (o["playlist"] as? Map<*, *>)?.str("name").orEmpty().ifBlank { "Playlist" }
        out += ImportItem.Playlist(name, null)
        for (v in (o["videos"] as? List<*>).orEmpty()) {
            val m = v as? Map<*, *> ?: continue
            val id = m.str("videoId")
            if (!YouTubeRefs.VIDEO_ID.matches(id)) continue
            out += ImportItem.PlaylistEntry(
                name, null, id, m.str("title"), YouTubeRefs.channelId(m.str("uploaderUrl")).orEmpty(), m.str("uploader"),
                m.long("duration").toInt().coerceAtLeast(0)
            )
        }
    }

    /** Piped's playlists (also in LibreTube's backup): a name and video addresses. */
    private fun pipedPlaylist(o: Map<*, *>?, out: MutableList<ImportItem>) {
        o ?: return
        val name = o.str("name").ifBlank { "Playlist" }
        out += ImportItem.Playlist(name, null)
        for (v in (o["videos"] as? List<*>).orEmpty()) {
            val id = YouTubeRefs.videoId(v as? String) ?: continue
            out += ImportItem.PlaylistEntry(name, null, id)
        }
    }

    /** What a profile's subscription list gives: a subscription, one to look up, or a counted skip. */
    private fun ImportItem.isSubscriptionItem(): Boolean =
        this is ImportItem.Subscription || this is ImportItem.ChannelByAddress || this is ImportItem.Skip

    /** A FreeTube document's items (profile, history entry, playlist or search); unknown kinds (settings) give none. */
    private fun freeTubeDoc(id: String, top: Map<String, Any?>, staged: List<ImportItem>, videos: List<Map<*, *>>): List<ImportItem> {
        val out = ArrayList<ImportItem>()
        when {
            // A profile: its subscriptions (the "All Channels" profile has every one).
            staged.any { it.isSubscriptionItem() } && (top.containsKey("bgColor") || top.containsKey("name")) ->
                out += staged.filter { it.isSubscriptionItem() }
            // Before profiles: one document per channel.
            top.containsKey("channelId") && YouTubeRefs.CHANNEL_ID.matches(top.str("channelId")) ->
                out += ImportItem.Subscription(top.str("channelId"), top.str("channelName"))
            top.containsKey("videoId") && top.containsKey("timeWatched") -> {
                val videoId = top.str("videoId")
                if (YouTubeRefs.VIDEO_ID.matches(videoId)) {
                    val duration = top.long("lengthSeconds").toInt().coerceAtLeast(0)
                    val progress = (top["watchProgress"] as? Number)?.toDouble()
                    out += ImportItem.Watch(
                        videoId = videoId,
                        title = top.str("title"),
                        channelId = top.str("authorId").takeIf { YouTubeRefs.CHANNEL_ID.matches(it) }.orEmpty(),
                        channelName = top.str("author"),
                        durationSec = duration,
                        time = dateOf(top["timeWatched"]),
                        positionSec = progress?.toInt() ?: -1
                    )
                }
            }
            top.containsKey("playlistName") -> {
                val playlist = HashMap<String, Any?>(top).apply { put("videos", videos) }
                freeTubePlaylist(playlist, id) { out += it }
            }
            // Search history: the query is the id.
            top.keys.all { it == "_id" || it == "lastUpdatedAt" } && top.containsKey("lastUpdatedAt") ->
                out += ImportItem.Search(id, dateOf(top["lastUpdatedAt"]))
        }
        return out
    }

    /**
     * A FreeTube playlist. Its Watch later (`_id` watchLater) is the app's Watch later; Favorites
     * stays a playlist of its own named as in FreeTube (the owner's choice: likes also teach
     * recommendations, favourites need not).
     */
    private fun freeTubePlaylist(o: Map<*, *>, id: String, sink: ImportSink) {
        val watchLater = id == "watchLater"
        val name = if (watchLater) BuiltInPlaylist.WATCH_LATER.title else o.str("playlistName").ifBlank { "Playlist" }
        val builtIn = if (watchLater) BuiltInPlaylist.WATCH_LATER.name else null
        sink.add(ImportItem.Playlist(name, builtIn))
        for (v in (o["videos"] as? List<*>).orEmpty()) {
            val m = v as? Map<*, *> ?: continue
            val videoId = m.str("videoId")
            if (!YouTubeRefs.VIDEO_ID.matches(videoId)) continue
            sink.add(
                ImportItem.PlaylistEntry(
                    name, builtIn, videoId, m.str("title"),
                    m.str("authorId").takeIf { YouTubeRefs.CHANNEL_ID.matches(it) }.orEmpty(), m.str("author"),
                    m.long("lengthSeconds").toInt().coerceAtLeast(0), dateOf(m["timeAdded"])
                )
            )
        }
    }

    /** A time: a number of ms, or NeDB's `{"$$date": ms}`. */
    private fun dateOf(value: Any?): Long = when (value) {
        is Number -> value.toLong()
        is Map<*, *> -> (value["\$\$date"] as? Number)?.toLong() ?: 0L
        else -> 0L
    }

    // ---- small helpers --------------------------------------------------------------------------

    /** A small value as Map / List / String / Long / Double / Boolean / null. Deeply nested values are skipped. */
    fun JsonReader.readAny(depth: Int): Any? {
        if (depth > 12) {
            skipValue()
            return null
        }
        return when (peek()) {
            JsonToken.BEGIN_OBJECT -> {
                val map = LinkedHashMap<String, Any?>()
                beginObject()
                while (hasNext()) map[nextName()] = readAny(depth + 1)
                endObject()
                map
            }
            JsonToken.BEGIN_ARRAY -> {
                val list = ArrayList<Any?>()
                beginArray()
                while (hasNext()) list += readAny(depth + 1)
                endArray()
                list
            }
            JsonToken.STRING -> nextString()
            JsonToken.NUMBER -> {
                val s = nextString()
                s.toLongOrNull() ?: s.toDoubleOrNull()
            }
            JsonToken.BOOLEAN -> nextBoolean()
            JsonToken.NULL -> { nextNull(); null }
            else -> { skipValue(); null }
        }
    }

    fun Map<*, *>.str(key: String): String = when (val v = this[key]) {
        is String -> v
        is Number -> v.toString()
        else -> ""
    }

    fun Map<*, *>.long(key: String): Long = when (val v = this[key]) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull() ?: v.toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }
}
