package com.example.imports

import android.database.sqlite.SQLiteDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Small files in the formats the import reads, made by the tests (the shapes come from each
 * project's source; see com.example.imports). Real public video and channel ids where it helps
 * reading; made-up ones elsewhere.
 */
object ImportFixtures {
    const val RICK = "dQw4w9WgXcQ"
    const val RICK_CHANNEL = "UCuAXFkgsw1L7xaCfnd5JJOw"
    const val QUEEN_SONG = "fJ9rUzIMcZQ"
    const val QUEEN_CHANNEL = "UCiMhD4jzUqG-IgPzUmmytRQ"
    const val DESPACITO = "kJQP7kiw5Fk"
    const val GANGNAM = "9bZkp7q19f0"
    const val KURZGESAGT = "UCsXVk37bltHxD1rDPwtNM8Q"
    const val VERITASIUM = "UCHnyfMqiRRG1u-2MsSQLbXA"
    const val BLUE_BROWN = "UCYO_jab_esuFRV4b17AJtAw"

    fun activity(title: String, url: String?, time: String, header: String = "YouTube", channel: Pair<String, String>? = null, ad: Boolean = false): String =
        buildString {
            append("{\"header\":\"").append(header).append("\",\"title\":").append(quote(title))
            if (url != null) append(",\"titleUrl\":").append(quote(url))
            if (channel != null) append(",\"subtitles\":[{\"name\":").append(quote(channel.second)).append(",\"url\":\"https://www.youtube.com/channel/").append(channel.first).append("\"}]")
            append(",\"time\":\"").append(time).append("\",\"products\":[\"YouTube\"],\"activityControls\":[\"YouTube watch history\"]")
            if (ad) append(",\"details\":[{\"name\":\"From Google Ads\"}]")
            append('}')
        }

    /** English watch-history.json: two views of one video, a song, an ad, a removed video and a post. */
    val takeoutHistoryEn: String = "[" + listOf(
        activity("Watched Never Gonna Give You Up", "https://www.youtube.com/watch?v=$RICK", "2026-11-02T10:00:00.123Z", channel = RICK_CHANNEL to "Rick Astley"),
        activity("Watched Never Gonna Give You Up", "https://www.youtube.com/watch?v=$RICK", "2026-10-01T09:00:00Z", channel = RICK_CHANNEL to "Rick Astley"),
        activity("Watched Bohemian Rhapsody", "https://music.youtube.com/watch?v=$QUEEN_SONG", "2026-10-15T08:00:00Z", "YouTube Music", QUEEN_CHANNEL to "Queen Official"),
        activity("Watched Buy this now", "https://www.youtube.com/watch?v=adadadadada", "2026-10-14T08:00:00Z", ad = true),
        activity("Watched a video that has been removed", null, "2026-10-13T08:00:00Z"),
        activity("Viewed a post", "https://www.youtube.com/post/UgkxAbCdEf", "2026-10-12T08:00:00Z"),
        // Another product's row ("My Activity" exports): ignored, not counted.
        activity("Searched for weather", "https://www.google.com/search?q=weather", "2026-10-11T08:00:00Z", header = "Search")
    ).joinToString(",") + "]"

    /** search-history.json rows share the shape; the query is in the address. */
    val takeoutSearchEn: String = "[" + listOf(
        activity("Searched for lofi hip hop", "https://www.youtube.com/results?search_query=lofi+hip+hop", "2026-11-01T10:00:00Z"),
        activity("Searched for kurzgesagt", "https://www.youtube.com/results?search_query=kurzgesagt", "2026-10-01T10:00:00Z")
    ).joinToString(",") + "]"

    /**
     * search-history.json with YouTube Music rows: its own address, and its header with a
     * YouTube address. Only the YouTube search is Home's.
     */
    val takeoutSearchMixed: String = "[" + listOf(
        activity("Searched for lofi hip hop", "https://www.youtube.com/results?search_query=lofi+hip+hop", "2026-11-01T10:00:00Z"),
        activity("Searched for dua lipa", "https://music.youtube.com/search?q=dua+lipa", "2026-11-02T10:00:00Z", header = "YouTube Music"),
        activity("Searched for queen", "https://www.youtube.com/results?search_query=queen", "2026-11-03T10:00:00Z", header = "YouTube Music")
    ).joinToString(",") + "]"

    private val WORDS = listOf(
        "Sonne", "Berge", "Reise", "Kochen", "Musik", "Physik", "Quanten", "Zug", "Meer", "Wald", "Stadt", "Nacht", "Licht", "Katze",
        "Hund", "Garten", "Brot", "Kaffee", "Schach", "Fußball", "Gitarre", "Klavier", "Sterne", "Mond", "Winter", "Sommer", "Herbst"
    )

    /** Diverse titles (no shared first or last word). */
    fun titles(n: Int): List<String> = List(n) { i -> "${WORDS[i % WORDS.size]} ${WORDS[(i * 7 + 3) % WORDS.size]} Teil ${i + 1} ${WORDS[(i * 5 + 1) % WORDS.size]}" }

    fun videoId(i: Int): String = "vid" + i.toString().padStart(8, '0')

    /** A Takeout history with the title wrapped by [wrap] (another language's "Watched …"). */
    fun takeoutWrapped(n: Int, wrap: (String) -> String): String =
        "[" + titles(n).mapIndexed { i, t -> activity(wrap(t), "https://www.youtube.com/watch?v=${videoId(i)}", "2026-10-%02dT08:00:00Z".format(i % 28 + 1)) }.joinToString(",") + "]"

    /**
     * Rows for videos removed or made private before the export: named by their address, in
     * English and German (stand-in words), without a channel; one with a channel keeps it.
     */
    val takeoutAddressRows: String = "[" + listOf(
        activity("Watched https://www.youtube.com/watch?v=$GANGNAM", "https://www.youtube.com/watch?v=$GANGNAM", "2026-10-03T08:00:00Z"),
        activity("Du hast https://www.youtube.com/watch?v=$DESPACITO angesehen", "https://www.youtube.com/watch?v=$DESPACITO", "2026-10-02T08:00:00Z"),
        activity("Watched https://www.youtube.com/watch?v=$RICK", "https://www.youtube.com/watch?v=$RICK", "2026-10-01T08:00:00Z", channel = RICK_CHANNEL to "Rick Astley"),
        activity("Watched Bohemian Rhapsody", "https://music.youtube.com/watch?v=$QUEEN_SONG", "2026-10-04T08:00:00Z", "YouTube Music", QUEEN_CHANNEL to "Queen Official")
    ).joinToString(",") + "]"

    /** The 2016 history format: snippet + contentDetails, no viewing time. */
    val takeoutOldHistory = """[
        {"kind":"youtube#playlistItem","snippet":{"title":"Gangnam Style","videoOwnerChannelTitle":"officialpsy"},"contentDetails":{"videoId":"$GANGNAM"}},
        {"kind":"youtube#playlistItem","snippet":{"title":"Despacito"},"contentDetails":{"videoId":"$DESPACITO"}}
    ]"""

    /** The old format's other playlists: Watch later, one of the account's own, its uploads; a history row with HL. */
    fun takeoutOldPlaylist(playlistId: String, videoId: String, title: String = "A video") =
        """[{"kind":"youtube#playlistItem","snippet":{"publishedAt":"2016-03-01T00:00:00.000Z","title":"$title","playlistId":"$playlistId","resourceId":{"kind":"youtube#video","videoId":"$videoId"}},"contentDetails":{"videoId":"$videoId"}}]"""

    /** Takeout's old likes.json. */
    val takeoutLikes = """[{"kind":"youtube#playlistItem","snippet":{"publishedAt":"2016-02-01T00:00:00.000Z","title":"Gangnam Style","playlistId":"LLabcdefghijkl","resourceId":{"kind":"youtube#video","videoId":"$GANGNAM"}},"contentDetails":{"videoId":"$GANGNAM"}}]"""

    private fun htmlCell(content: String, header: String = "YouTube", caption: String = "<b>Products:</b><br>&emsp;YouTube<br>") =
        "<div class=\"outer-cell mdl-cell mdl-cell--12-col mdl-shadow--2dp\"><div class=\"mdl-grid\"><div class=\"header-cell mdl-cell mdl-cell--12-col\">" +
            "<p class=\"mdl-typography--title\">$header<br></p></div><div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1\">$content</div>" +
            "<div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1 mdl-typography--text-right\"></div>" +
            "<div class=\"content-cell mdl-cell mdl-cell--12-col mdl-typography--caption\">$caption</div></div></div>"

    /** watch-history.html: English time, a German time, a French time, an ad and two removed videos. */
    val takeoutHistoryHtml: String = "<!DOCTYPE html><html><head><style>.outer { color: red; }</style></head><body><div class=\"mdl-grid\">" +
        htmlCell("Watched&nbsp;<a href=\"https://www.youtube.com/watch?v=$RICK\">Never Gonna Give You Up</a><br><a href=\"https://www.youtube.com/channel/$RICK_CHANNEL\">Rick Astley</a><br>Mar 8, 2018, 5:14:40\u202FPM CET<br>") +
        htmlCell("<a href=\"https://www.youtube.com/watch?v=$DESPACITO\">Luis Fonsi - Despacito ft. Daddy Yankee</a> angesehen<br><a href=\"https://www.youtube.com/channel/UCLp8RBhQHu9wSsq62j_Md6A\">Luis Fonsi</a><br>08.03.2018, 17:14:40 MEZ<br>") +
        htmlCell("Vous avez regardé <a href=\"https://music.youtube.com/watch?v=$QUEEN_SONG\">Bohemian Rhapsody &amp; more</a><br>8 mars 2018, 17:14:40 UTC+1<br>", header = "YouTube Music") +
        htmlCell("Watched <a href=\"https://www.youtube.com/watch?v=adadadadada\">An ad</a><br>Mar 8, 2018, 5:00:00 PM CET<br>", caption = "<b>Details:</b><br>&emsp;From Google Ads<br>") +
        htmlCell("Watched a video that has been removed<br>Mar 8, 2018, 4:00:00 PM CET<br>") +
        // Removed before the export: the link's text is the address, and no channel.
        htmlCell("Watched <a href=\"https://www.youtube.com/watch?v=$GANGNAM\">https://www.youtube.com/watch?v=$GANGNAM</a><br>Mar 8, 2018, 3:30:00 PM CET<br>") +
        htmlCell("Searched for <a href=\"https://www.google.com/search?q=weather\">weather</a><br>Mar 8, 2018, 3:00:00 PM CET<br>", header = "Search") +
        "</div></body></html>"

    /** search-history.html: a YouTube search and a YouTube Music one. */
    val takeoutSearchHtml: String = "<!DOCTYPE html><html><head></head><body><div class=\"mdl-grid\">" +
        htmlCell("Searched for <a href=\"https://www.youtube.com/results?search_query=kurzgesagt\">kurzgesagt</a><br>Mar 8, 2018, 5:14:40\u202FPM CET<br>") +
        htmlCell("Searched for <a href=\"https://music.youtube.com/search?q=dua+lipa\">dua lipa</a><br>Mar 8, 2018, 5:20:00\u202FPM CET<br>", header = "YouTube Music") +
        "</div></body></html>"

    val subscriptionsEn = "Channel Id,Channel Url,Channel Title\n" +
        "$KURZGESAGT,http://www.youtube.com/channel/$KURZGESAGT,Kurzgesagt – In a Nutshell\n" +
        "$VERITASIUM,http://www.youtube.com/channel/$VERITASIUM,\"Veritasium, Science\"\n"

    /** German headers, a byte order mark, CRLF and a title with quotes in it. */
    val subscriptionsDe = "\uFEFFKanal-ID,Kanal-URL,Kanaltitel\r\n" +
        "$BLUE_BROWN,http://www.youtube.com/channel/$BLUE_BROWN,3Blue1Brown\r\n" +
        "$KURZGESAGT,http://www.youtube.com/channel/$KURZGESAGT,\"Der \"\"beste\"\" Kanal\"\r\n"

    val subscriptionsZh = "頻道 ID,頻道網址,頻道名稱\n$VERITASIUM,http://www.youtube.com/channel/$VERITASIUM,真理元素\n"

    val subscriptionsJson = """[{"kind":"youtube#subscription","snippet":{"title":"Kurzgesagt","resourceId":{"kind":"youtube#channel","channelId":"$KURZGESAGT"}}}]"""

    val subscriptionsOpml = """<opml version="1.1"><body><outline text="YouTube Subscriptions" title="YouTube Subscriptions">
        <outline text="Kurzgesagt" title="Kurzgesagt &amp; friends" type="rss" xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=$KURZGESAGT"/>
        <outline text="Veritasium" title="Veritasium" type="rss" xmlUrl="https://invidious.example/feed/channel/$VERITASIUM"/>
        </outline></body></opml>"""

    /** Older Takeout: one file per playlist in two blocks. */
    val playlistTwoBlocks = "Playlist Id,Channel Id,Time Created,Time Updated,Title,Description,Visibility\n" +
        "PLabcdefghijklmnopqrstuvwxyz012345,$RICK_CHANNEL,2018-04-24 09:05:28 UTC,2019-01-01 00:00:00 UTC,Road trip,,Private\n" +
        "\n" +
        "Video Id,Time Added\n" +
        "$RICK,2018-04-24 09:05:28 UTC\n" +
        "$DESPACITO,2018-04-25 09:05:28 UTC\n"

    val watchLaterCsv = "Video ID,Playlist Video Creation Timestamp\n$GANGNAM,2018-04-24T09:05:28+00:00\n$RICK,2018-04-25T09:05:28+00:00\n"

    /** A playlist's videos with the header in Traditional Chinese (as quoted in FreeTube issue 5057). */
    val playlistZhCsv = "影片 ID,播放清單影片的建立時間戳記\n$QUEEN_SONG,2018-04-24T09:05:28+00:00\n"

    /** Newer Takeout's playlists.csv: tells that "Mag ich" is the Liked list (LL). */
    val playlistIndexCsv = "Playlist ID,Add new videos to top,Playlist Title (Original),Playlist Title (Original) Language,Playlist Create Timestamp,Playlist Update Timestamp,Playlist Video Order,Playlist Visibility\n" +
        "LL,False,Mag ich,,2015-01-01T00:00:00+00:00,2026-01-01T00:00:00+00:00,Manual,Private\n" +
        "PLzyxwvutsrqponmlkjihgfedcba543210,False,Road trip,,2018-04-24T09:05:28+00:00,2019-01-01T00:00:00+00:00,Manual,Private\n"

    val musicLibraryCsv = "Song Title,Album Title,Artist Name,Duration\nBohemian Rhapsody,A Night at the Opera,Queen,355\nDespacito,Vida,Luis Fonsi,282\n"

    fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** An English Takeout zip, with an uploaded video (5 MB) the import passes over. */
    /** watch-history.html of an English (UK) account: the day first, 24-hour times. */
    val takeoutHistoryHtmlGb: String = "<html><body><div class=\"mdl-grid\">" +
        htmlCell("Watched&nbsp;<a href=\"https://www.youtube.com/watch?v=$RICK\">Never Gonna Give You Up</a><br><a href=\"https://www.youtube.com/channel/$RICK_CHANNEL\">Rick Astley</a><br>8 Mar 2018, 17:14:40 GMT<br>") +
        htmlCell("Watched <a href=\"https://www.youtube.com/watch?v=$DESPACITO\">Despacito</a><br>21 Sept 2018, 09:05:00 BST<br>") +
        "</div></body></html>"

    fun takeoutZipEn(): ByteArray {
        val base = "Takeout/YouTube and YouTube Music/"
        return zip(
            listOf(
                "Takeout/archive_browser.html" to "<html><body>Archive</body></html>".toByteArray(),
                base + "history/watch-history.json" to takeoutHistoryEn.toByteArray(),
                base + "history/search-history.json" to takeoutSearchEn.toByteArray(),
                base + "subscriptions/subscriptions.csv" to subscriptionsEn.toByteArray(),
                base + "playlists/Watch later-videos.csv" to watchLaterCsv.toByteArray(),
                base + "videos/My holiday.mp4" to ByteArray(5 shl 20) { (it % 251).toByte() },
                base + "music (library and uploads)/music library songs.csv" to musicLibraryCsv.toByteArray()
            )
        )
    }

    /** A German Takeout zip: other folder and file names, the same contents. */
    fun takeoutZipDe(): ByteArray {
        val base = "Takeout/YouTube und YouTube Music/"
        return zip(
            listOf(
                base + "Verlauf/Wiedergabeverlauf.json" to takeoutWrapped(25) { "Du hast $it angesehen" }.toByteArray(),
                base + "Abos/Abos.csv" to subscriptionsDe.toByteArray(),
                base + "Playlists/Playlists.csv" to playlistIndexCsv.toByteArray(),
                base + "Playlists/Mag ich-Videos.csv" to watchLaterCsv.toByteArray()
            )
        )
    }

    val newPipeSubscriptions = """{"app_version":"0.24.1","app_version_int":991,"subscriptions":[
        {"service_id":0,"url":"https://www.youtube.com/channel/$KURZGESAGT","name":"Kurzgesagt"},
        {"service_id":0,"url":"https://www.youtube.com/user/somebody","name":"Somebody"},
        {"service_id":1,"url":"https://soundcloud.com/someone","name":"Someone"}]}"""

    /**
     * A NewPipe database made with the real tables ([schemaResource]: NewPipe 9 or PipePipe 902):
     * three subscriptions (YouTube, a /user/ address, SoundCloud), a video watched twice with a
     * finished position, a song, a live stream in a playlist, a bookmarked playlist and two searches.
     * [oddPlaylists]: the playlists' videos kept without their order (a table this version does not read).
     */
    fun newPipeDb(file: File, schemaResource: String, version: Int, pipePipe: Boolean = false, oddPlaylists: Boolean = false): File {
        // A journal left from an earlier run would be applied to the new file.
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val sql = ImportFixtures::class.java.classLoader!!.getResourceAsStream(schemaResource)!!.bufferedReader().readText()
        for (statement in sql.lines().filter { !it.startsWith("--") }.joinToString("\n").split(";\n")) {
            if (statement.isNotBlank()) db.execSQL(statement)
        }
        db.execSQL("PRAGMA user_version = $version")
        if (oddPlaylists) {
            db.execSQL("DROP TABLE playlist_stream_join")
            db.execSQL("CREATE TABLE playlist_stream_join (playlist_id INTEGER NOT NULL, stream_id INTEGER NOT NULL)")
        }
        val order = if (oddPlaylists) "" else ", join_index"
        val first = if (oddPlaylists) "" else ", 0"
        val second = if (oddPlaylists) "" else ", 1"
        val paid = if (pipePipe) ", is_paid" else ""
        val paidValue = if (pipePipe) ", 0" else ""
        db.execSQL("INSERT INTO subscriptions (service_id, url, name, notification_mode) VALUES (0, 'https://www.youtube.com/channel/$KURZGESAGT', 'Kurzgesagt', 0)")
        db.execSQL("INSERT INTO subscriptions (service_id, url, name, notification_mode) VALUES (0, 'https://www.youtube.com/user/somebody', 'Somebody', 0)")
        db.execSQL("INSERT INTO subscriptions (service_id, url, name, notification_mode) VALUES (1, 'https://soundcloud.com/someone', 'Someone', 0)")
        db.execSQL("INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, uploader_url$paid) VALUES (1, 0, 'https://www.youtube.com/watch?v=$RICK', 'Never Gonna Give You Up', 'VIDEO_STREAM', 213, 'Rick Astley', 'https://www.youtube.com/channel/$RICK_CHANNEL'$paidValue)")
        db.execSQL("INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, uploader_url$paid) VALUES (2, 0, 'https://www.youtube.com/watch?v=$QUEEN_SONG', 'Bohemian Rhapsody', 'AUDIO_STREAM', 355, 'Queen Official', 'https://www.youtube.com/channel/$QUEEN_CHANNEL'$paidValue)")
        db.execSQL("INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, uploader_url$paid) VALUES (3, 0, 'https://www.youtube.com/watch?v=jfKfPfyJRdk', 'lofi hip hop radio', 'LIVE_STREAM', 0, 'Lofi Girl', 'https://www.youtube.com/@LofiGirl'$paidValue)")
        db.execSQL("INSERT INTO stream_history (stream_id, access_date, repeat_count) VALUES (1, 1760000000000, 1)")
        db.execSQL("INSERT INTO stream_history (stream_id, access_date, repeat_count) VALUES (1, 1761000000000, 2)")
        db.execSQL("INSERT INTO stream_history (stream_id, access_date, repeat_count) VALUES (2, 1762000000000, 1)")
        db.execSQL("INSERT INTO stream_state (stream_id, progress_time) VALUES (1, 200000)")
        db.execSQL("INSERT INTO stream_state (stream_id, progress_time) VALUES (2, 60000)")
        if (pipePipe) {
            db.execSQL("INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, uploader_url, is_paid) VALUES (4, 5, 'https://www.bilibili.com/video/BV1xx411c7mD', 'Bilibili video', 'VIDEO_STREAM', 100, 'Someone', '', 0)")
            db.execSQL("INSERT INTO stream_history (stream_id, access_date, repeat_count) VALUES (4, 1762500000000, 1)")
            db.execSQL("INSERT INTO playlists (uid, name, thumbnail_url, display_index) VALUES (1, 'Favourites', '', 0)")
            db.execSQL("INSERT INTO plugin_services (service_id, plugin_id, name, repository_url) VALUES (7, 'x', 'X', 'https://example.com')")
        } else if (version >= 9) {
            db.execSQL("INSERT INTO playlists (uid, name, is_thumbnail_permanent, thumbnail_stream_id, display_index) VALUES (1, 'Favourites', 0, 1, 0)")
        } else {
            // Before version 9 playlists had no display_index.
            db.execSQL("INSERT INTO playlists (uid, name, is_thumbnail_permanent, thumbnail_stream_id) VALUES (1, 'Favourites', 0, 1)")
        }
        db.execSQL("INSERT INTO playlist_stream_join (playlist_id, stream_id$order) VALUES (1, 1$first)")
        db.execSQL("INSERT INTO playlist_stream_join (playlist_id, stream_id$order) VALUES (1, 3$second)")
        if (version >= 9) {
            db.execSQL("INSERT INTO remote_playlists (service_id, name, url, display_index) VALUES (0, 'Bookmarked', 'https://www.youtube.com/playlist?list=PLx', 0)")
        } else {
            db.execSQL("INSERT INTO remote_playlists (service_id, name, url) VALUES (0, 'Bookmarked', 'https://www.youtube.com/playlist?list=PLx')")
        }
        db.execSQL("INSERT INTO search_history (creation_date, service_id, search) VALUES (1761500000000, 0, 'never gonna')")
        db.execSQL("INSERT INTO search_history (creation_date, service_id, search) VALUES (1761600000000, 1, 'soundcloud only')")
        db.close()
        return file
    }

    val libreTube = """{"format":"Piped","version":1,
        "watchHistory":[
          {"videoId":"$GANGNAM","title":"Gangnam Style","uploadDate":"2012-07-15","uploader":"officialpsy","uploaderUrl":"/channel/UCrDkAvwZum-UTjHmzDI2iIw","uploaderAvatar":"a","thumbnailUrl":"t","duration":253,"isShort":false},
          {"videoId":"$DESPACITO","title":"Despacito","uploadDate":"2017-01-12","uploader":"Luis Fonsi","uploaderUrl":"/channel/UCLp8RBhQHu9wSsq62j_Md6A","duration":282},
          {"videoId":"$RICK","title":"Never Gonna Give You Up","uploader":"Rick Astley","uploaderUrl":"/channel/$RICK_CHANNEL","duration":213}],
        "watchPositions":[{"videoId":"$DESPACITO","position":141000},{"videoId":"$RICK","position":212000}],
        "searchHistory":[{"query":"lofi hip hop"}],
        "localSubscriptions":[{"channelId":"$KURZGESAGT","name":"Kurzgesagt","avatar":"a","verified":true}],
        "subscriptions":[{"channelId":"$VERITASIUM","name":"Veritasium"}],
        "localPlaylists":[{"playlist":{"id":1,"name":"Chill","thumbnailUrl":"t","description":""},
          "videos":[{"id":1,"playlistId":1,"videoId":"$QUEEN_SONG","title":"Bohemian Rhapsody","uploader":"Queen Official","uploaderUrl":"/channel/$QUEEN_CHANNEL","duration":355}]}],
        "playlists":[{"name":"Piped list","type":"playlist","visibility":"private","videos":["https://youtube.com/watch?v=$RICK"]}],
        "playlistBookmarks":[{"playlistId":"PLx","playlistName":"Bookmarked","videos":3}],
        "preferences":[{"key":"theme","value":"dark"}],"customInstances":[],"groups":[{"name":"Science","channels":["$VERITASIUM"]}],
        "someNewKey":{"x":[1,2,{"y":null}]}}"""

    /** FreeTube's profiles.db as it is on disk: an updated line, a deleted profile and an index line. */
    val freeTubeProfiles = listOf(
        """{"name":"All Channels","bgColor":"#000000","textColor":"#FFFFFF","subscriptions":[{"id":"$KURZGESAGT","name":"Kurzgesagt","thumbnail":null}],"_id":"allChannels"}""",
        """{"name":"Science","bgColor":"#ff0000","textColor":"#ffffff","subscriptions":[{"id":"$VERITASIUM","name":"Veritasium","thumbnail":null}],"_id":"abc123"}""",
        """{"name":"All Channels","bgColor":"#000000","textColor":"#FFFFFF","subscriptions":[{"id":"$KURZGESAGT","name":"Kurzgesagt","thumbnail":null},{"id":"$BLUE_BROWN","name":"3Blue1Brown","thumbnail":null}],"_id":"allChannels"}""",
        """{"${'$'}${'$'}deleted":true,"_id":"abc123"}""",
        """{"${'$'}${'$'}indexCreated":{"fieldName":"name","unique":false,"sparse":false}}"""
    ).joinToString("\n") + "\n"

    val freeTubeHistory = listOf(
        """{"videoId":"$RICK","title":"Never Gonna Give You Up","author":"Rick Astley","authorId":"$RICK_CHANNEL","published":1256453400000,"description":"The official video","viewCount":1,"lengthSeconds":213,"watchProgress":100,"timeWatched":1795000000000,"isLive":false,"type":"video","_id":"$RICK"}""",
        """{"videoId":"$DESPACITO","title":"Despacito","author":"Luis Fonsi","authorId":"UCLp8RBhQHu9wSsq62j_Md6A","published":1484000000000,"description":"","viewCount":1,"lengthSeconds":282,"watchProgress":30.5,"timeWatched":1794000000000,"isLive":false,"type":"video","_id":"$DESPACITO"}""",
        """{"videoId":"$RICK","title":"Never Gonna Give You Up","author":"Rick Astley","authorId":"$RICK_CHANNEL","published":1256453400000,"description":"The official video","viewCount":1,"lengthSeconds":213,"watchProgress":213,"timeWatched":1796000000000,"isLive":false,"type":"video","_id":"$RICK"}"""
    ).joinToString("\n") + "\n"

    val freeTubePlaylists = listOf(
        """{"playlistName":"Favorites","protected":true,"description":"","videos":[{"videoId":"$DESPACITO","title":"Despacito","author":"Luis Fonsi","authorId":"UCLp8RBhQHu9wSsq62j_Md6A","lengthSeconds":282,"timeAdded":1765000000000,"playlistItemId":"1d2e","type":"video"}],"_id":"favorites","createdAt":{"${'$'}${'$'}date":1700000000000},"lastUpdatedAt":1765000000000}""",
        """{"playlistName":"Watch Later","protected":true,"description":"","videos":[{"videoId":"$GANGNAM","title":"Gangnam Style","author":"officialpsy","authorId":"UCrDkAvwZum-UTjHmzDI2iIw","lengthSeconds":253,"timeAdded":1765000000000,"playlistItemId":"3f4a","type":"video"}],"_id":"watchLater","createdAt":1700000000000,"lastUpdatedAt":1765000000000}"""
    ).joinToString("\n") + "\n"

    val freeTubeSearch = """{"_id":"lofi","lastUpdatedAt":1765000000000}""" + "\n"

    /** FreeTube's playlist export before 0.20: one JSON array. */
    val freeTubeOldPlaylists = """[{"playlistName":"Old list","videos":[{"videoId":"$RICK","title":"Never Gonna Give You Up","author":"Rick Astley","authorId":"$RICK_CHANNEL","lengthSeconds":213,"timeAdded":1}],"_id":"old1"}]"""

    private fun quote(s: String): String = org.json.JSONObject.quote(s)
}
