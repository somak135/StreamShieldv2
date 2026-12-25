package com.example.scrobble

import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.data.SmartSection
import com.example.data.WebVideoState
import com.example.download.OfflineDownloader
import com.example.download.RankedSong
import com.example.download.SmartDownloads
import com.example.download.SongInfo
import com.example.offline.QueueSong
import com.example.offline.UpNextCache
import com.example.recommend.MusicSong
import com.example.recommend.MusicSource
import com.example.ui.downloadTargetOf
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which plays go to ListenBrainz, when they count, and what is sent (ScrobbleRule's KDoc). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobbleRuleTest {

    @Test
    fun `a song counts at half its length or 4 minutes, whichever comes first`() {
        // duration, listened, counts
        val table = listOf(
            Triple(29, 29, false),      // under 30 s: never
            Triple(30, 14, false),
            Triple(30, 15, true),       // 30 s is long enough; half of it
            Triple(181, 90, false),     // half of an odd length is rounded up
            Triple(181, 91, true),
            Triple(180, 89, false),     // a 3-minute song counts at 90 s
            Triple(180, 90, true),
            Triple(480, 239, false),    // an 8-minute song: 4 minutes, not half
            Triple(480, 240, true),
            Triple(600, 240, true),     // a 10-minute song at 240 s
            Triple(900, 240, true),     // 15 minutes is still a song
            Triple(901, 900, false),    // longer: a mix, a set, a podcast
            Triple(0, 500, false)       // length not known
        )
        for ((duration, listened, counts) in table) {
            assertEquals("$duration s song, $listened s listened", counts, ScrobbleRule.counts(duration, listened))
        }
        assertEquals(90, ScrobbleRule.thresholdSec(180))
        assertEquals(240, ScrobbleRule.thresholdSec(600))
    }

    @Test
    fun `only songs, never Shorts, 30 s to 15 min`() {
        assertTrue(ScrobbleRule.eligible(song = true, short = false, durationSec = 200))
        assertFalse(ScrobbleRule.eligible(song = false, short = false, durationSec = 200))
        assertFalse(ScrobbleRule.eligible(song = true, short = true, durationSec = 40))
        assertFalse(ScrobbleRule.eligible(song = true, short = false, durationSec = 29))
        assertTrue(ScrobbleRule.eligible(song = true, short = false, durationSec = 30))
        assertTrue(ScrobbleRule.eligible(song = true, short = false, durationSec = 900))
        assertFalse(ScrobbleRule.eligible(song = true, short = false, durationSec = 901))
    }

    private fun download(origin: String, fromMusicTab: Boolean, music: Boolean = true) = OfflineItemEntity(
        id = "vid00000001:a", videoId = "vid00000001", title = "Title", channelId = "", channelName = "Channel",
        durationSec = 200, isMusic = music, audioOnly = true, targetHeight = 0, qualityLabel = "", origin = origin,
        status = OfflineStatus.DONE.name, totalBytes = 1, downloadedBytes = 1, location = "/nowhere", mimeType = "audio/mp4",
        error = "", createdAt = 1, completedAt = 1, smartSection = "", smartRank = 0, fromMusicTab = fromMusicTab
    )

    private fun played(item: OfflineItemEntity) = WebVideoState.ofDownload(item, durationSec = 200, positionSec = 60, isPlaying = true, ended = false)

    @Test
    fun `downloads are songs only from YouTube Music, not from the normal player`() {
        // YouTube Music's page: a song. The normal player: never, music videos included.
        val page = WebVideoState(videoId = "vid00000001", url = "https://music.youtube.com/watch?v=vid00000001", title = "Song")
        assertTrue(page.isListenBrainzSong)
        val video = page.copy(url = "https://m.youtube.com/watch?v=vid00000001", category = "Music")
        assertFalse(video.isSong || video.isListenBrainzSong)
        // Downloaded in the Music tab, a smart download marked as a song, the up-next cache: songs.
        assertTrue(played(download(OfflineOrigin.MANUAL.name, fromMusicTab = true)).isListenBrainzSong)
        assertTrue(played(download(OfflineOrigin.SMART.name, fromMusicTab = true)).isListenBrainzSong)
        assertTrue(played(download(UpNextCache.ORIGIN, fromMusicTab = true)).isListenBrainzSong)
        // A music video downloaded in the normal player: still music (the widget shows it, Recap
        // and recommendations count it), but not a song for ListenBrainz.
        val fromPlayer = played(download(OfflineOrigin.MANUAL.name, fromMusicTab = false))
        assertEquals("offline:vid00000001:a", fromPlayer.url)
        assertTrue(fromPlayer.isMusic && fromPlayer.isSong)
        assertFalse(fromPlayer.isListenBrainzSong)
        // A video download is neither.
        val plain = played(download(OfflineOrigin.MANUAL.name, fromMusicTab = false, music = false))
        assertFalse(plain.isMusic || plain.isSong || plain.isListenBrainzSong)
        // Only a download carries the mark: the pages never set it.
        assertFalse(video.copy(fromMusicTab = true).isListenBrainzSong)

        // The player's Download button marks what YouTube Music's page shows (and a downloaded
        // song from there), not the normal player's music video.
        assertTrue(downloadTargetOf(page).fromMusicTab)
        assertFalse(downloadTargetOf(video).fromMusicTab)
        assertTrue(downloadTargetOf(video).isMusic)
        assertTrue(downloadTargetOf(played(download(OfflineOrigin.SMART.name, fromMusicTab = true))).fromMusicTab)
        assertFalse(downloadTargetOf(fromPlayer).fromMusicTab)
        // Download in Quick picks: YouTube Music's title and artist, a song from there.
        val pick = downloadTargetOf(MusicSong("vid00000002", "Pick", "Singer", "UCx", 200, 0L, 0L, false, MusicSource.RELATED))
        assertEquals(listOf("Pick", "Singer"), listOf(pick.title, pick.channelName))
        assertTrue(pick.isMusic && pick.fromMusicTab)
    }

    @Test
    fun `smart downloads are songs only on a Topic channel`() {
        // YouTube's channels for an artist's songs (Art Tracks) end in " - Topic", exactly.
        val channels = listOf(
            "Daft Punk - Topic" to true,
            "Beyoncé - Topic" to true,
            "DaftPunkVEVO" to false,          // a music video's channel
            "Daft Punk" to false,             // the artist's own channel
            "Universal Music Group" to false, // a label's
            "Topic Band" to false,
            "Daft Punk - Topics" to false,
            "Daft Punk - topic" to false,
            "" to false,
            // Compilations' songs: the artist would be "Various Artists".
            "Various Artists - Topic" to false,
            "The Various Artists - Topic" to true
        )
        for ((channel, song) in channels) assertEquals(channel, song, ScrobbleRule.isArtTrackChannel(channel))

        // A smart download is marked when it is chosen, on the candidate's channel: an Art Track
        // from the library or a related list is a song, a music video ("Artist - Song (Official
        // Video)" by a label's channel) is not, whichever section picked it.
        fun chosen(title: String, channel: String, section: SmartSection) =
            SmartDownloads.newSmartItem(RankedSong(SongInfo("vid00000003", title, "", channel, 200), 1.0, section), 1L)
        val artTrack = chosen("Song", "Singer - Topic", SmartSection.YOUR_MUSIC)
        val musicVideo = chosen("Singer - Song (Official Video)", "SingerVEVO", SmartSection.DISCOVER)
        assertTrue(artTrack.isSmart && artTrack.fromMusicTab)
        assertTrue(musicVideo.isSmart && musicVideo.isMusic)
        assertFalse(musicVideo.fromMusicTab)
        assertFalse(chosen("Singer - Song (Official Video)", "Universal Music", SmartSection.YOUR_MUSIC).fromMusicTab)
        assertFalse(chosen("Song", "Various Artists - Topic", SmartSection.DISCOVER).fromMusicTab)

        // Played (after the download, under NewPipe's names, OfflineDao.markDone's smartSong): the
        // Art Track goes to ListenBrainz as the song by the artist, the music video never.
        val doneArtTrack = artTrack.copy(status = OfflineStatus.DONE.name, location = "/nowhere")
        assertTrue(played(doneArtTrack).isListenBrainzSong)
        assertEquals("Singer", ScrobbleRule.listenOf(doneArtTrack.title, doneArtTrack.channelName, 1_766_664_000_000L, 200, true)!!.artist)
        val doneMusicVideo = musicVideo.copy(status = OfflineStatus.DONE.name, location = "/nowhere")
        assertTrue(played(doneMusicVideo).isSong)
        assertFalse(played(doneMusicVideo).isListenBrainzSong)
        // Downloaded again from the player showing it, the music video is no song either.
        assertFalse(downloadTargetOf(played(doneMusicVideo)).fromMusicTab)
        assertTrue(downloadTargetOf(played(doneArtTrack)).fromMusicTab)
    }

    @Test
    fun `up-next songs are songs under the queue's names or an Art Track's`() {
        // YouTube Music's queue gave both names: a song, whatever YouTube calls the video.
        val queued = QueueSong("vid00000004", "Song", "Singer", "UCx", 200)
        assertEquals(queued to true, UpNextCache.named(queued, "Singer - Song (Official Video)", "SingerVEVO"))
        // A name the queue left blank comes from YouTube: still a song on an Art Track's channel
        // (its YouTube title is the song's)...
        assertEquals(
            queued.copy(artist = "Singer - Topic") to true,
            UpNextCache.named(queued.copy(artist = ""), "Song", "Singer - Topic")
        )
        assertEquals(
            queued.copy(title = "Song", artist = "Singer - Topic") to true,
            UpNextCache.named(queued.copy(title = "", artist = ""), "Song", "Singer - Topic")
        )
        // ...but a music video's YouTube names are not a song's title and artist.
        assertEquals(
            queued.copy(artist = "SingerVEVO") to false,
            UpNextCache.named(queued.copy(artist = ""), "Singer - Song (Official Video)", "SingerVEVO")
        )
        assertEquals(
            queued.copy(title = "Singer - Song (Official Video)") to false,
            UpNextCache.named(queued.copy(title = ""), "Singer - Song (Official Video)", "SingerVEVO")
        )
        assertFalse(UpNextCache.named(queued.copy(artist = ""), "Song", "Various Artists - Topic").second)
        assertFalse(UpNextCache.named(queued.copy(artist = ""), null, null).second)
        // Played from the cache, only the songs go to ListenBrainz.
        val cached = download(UpNextCache.ORIGIN, fromMusicTab = false)
        assertFalse(played(cached).isListenBrainzSong)
        assertTrue(played(cached).isSong)
    }

    @Test
    fun `a Music tab download keeps YouTube Music's names`() {
        // What NewPipe reads for a music video: YouTube's title, by the uploader.
        fun kept(item: OfflineItemEntity) = OfflineDownloader.keptNames(item, "Singer - Song (Official Video)", "SingerVEVO")
        val youTube = "Singer - Song (Official Video)" to "SingerVEVO"
        // Downloaded in the Music tab: the title and artist YouTube Music showed there.
        val musicTab = download(OfflineOrigin.MANUAL.name, fromMusicTab = true).copy(title = "Song", channelName = "Singer")
        assertEquals("Song" to "Singer", kept(musicTab))
        // In the normal player, and smart downloads (names from the library or YouTube's lists): YouTube's.
        assertEquals(youTube, kept(musicTab.copy(fromMusicTab = false)))
        assertEquals(youTube, kept(musicTab.copy(origin = OfflineOrigin.SMART.name)))
        // A blank name is filled from the other side.
        assertEquals("Singer - Song (Official Video)" to "Singer", kept(musicTab.copy(title = "")))
        assertEquals("Song" to "Singer", OfflineDownloader.keptNames(musicTab.copy(fromMusicTab = false), null, ""))
    }

    @Test
    fun `the artist loses YouTube's Topic and the listen its start in seconds`() {
        assertEquals("Daft Punk", ScrobbleRule.cleanArtist(" Daft Punk - Topic "))
        assertEquals("Topic Band", ScrobbleRule.cleanArtist("Topic Band"))
        val listen = ScrobbleRule.listenOf(" One More Time ", "Daft Punk - Topic", 1_766_664_000_999L, 320, offline = false)!!
        assertEquals(Listen(1_766_664_000L, "Daft Punk", "One More Time", 320, "music.youtube.com"), listen)
        // A downloaded song names no service.
        assertEquals("", ScrobbleRule.listenOf("Song", "Artist", 1_766_664_000_000L, 200, offline = true)!!.service)
        // Nothing to send without a title or artist, or with a clock from before 2002.
        assertNull(ScrobbleRule.listenOf("", "Artist", 1_766_664_000_000L, 200, false))
        assertNull(ScrobbleRule.listenOf("Song", " - Topic", 1_766_664_000_000L, 200, false))
        assertNull(ScrobbleRule.listenOf("Song", "Artist", 1_000_000_000_000L, 200, false))
    }

    @Test
    fun `the payload is what ListenBrainz takes, oldest first, without link or msid`() {
        val late = Listen(1_766_664_300L, "Artist B", "Song B", 200, "music.youtube.com")
        val early = Listen(1_766_664_000L, "Artist A", "Song \"A\"", 185, "")
        assertEquals(
            """{"listen_type":"import","payload":[""" +
                """{"listened_at":1766664000,"track_metadata":{"artist_name":"Artist A","track_name":"Song \"A\"",""" +
                """"additional_info":{"duration_ms":185000,"submission_client":"StreamShield"}}},""" +
                """{"listened_at":1766664300,"track_metadata":{"artist_name":"Artist B","track_name":"Song B",""" +
                """"additional_info":{"duration_ms":200000,"submission_client":"StreamShield","music_service":"music.youtube.com"}}}]}""",
            ScrobbleRule.submitBody(ListenType.IMPORT, listOf(late, early))
        )
        val single = JSONObject(ScrobbleRule.submitBody(ScrobbleRule.typeFor(1), listOf(late)))
        assertEquals("single", single.getString("listen_type"))
        // "Playing now" has no listened_at.
        val now = JSONObject(ScrobbleRule.submitBody(ListenType.PLAYING_NOW, listOf(late)))
        assertEquals("playing_now", now.getString("listen_type"))
        val item = now.getJSONArray("payload").getJSONObject(0)
        assertFalse(item.has("listened_at"))
        val info = item.getJSONObject("track_metadata").getJSONObject("additional_info")
        // duration_ms only (never both), no origin_url, no recording_msid anywhere.
        assertFalse(info.has("duration"))
        val all = ScrobbleRule.submitBody(ListenType.IMPORT, listOf(late, early)) + now.toString()
        assertFalse(all.contains("origin_url"))
        assertFalse(all.contains("msid"))
        assertFalse(all.contains("youtube.com/watch"))
        assertEquals("import", ScrobbleRule.typeFor(2).key)
    }
}
