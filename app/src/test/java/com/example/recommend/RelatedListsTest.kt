package com.example.recommend

import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Related lists read light (m.youtube's `next` answer, YouTube Music's radio), the page's
 * report of them, and the log of what lists showed (shapes from the live site, 21 Dec 2026;
 * values made up).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelatedListsTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_000L * day

    // m.youtube.com: videoWithContextRenderers (title in "headline", no age), then the same
    // videos as end-screen suggestions (with the age); a live stream and a Short.
    private val mwebNext = """
    {"currentVideoEndpoint":{"watchEndpoint":{"videoId":"seedVideo01"}},
     "contents":{"singleColumnWatchNextResults":{"results":{"results":{"contents":[{"itemSectionRenderer":{"contents":[
      {"videoWithContextRenderer":{"videoId":"relatedVid1","headline":{"runs":[{"text":"First"}]},
        "shortBylineText":{"runs":[{"text":"Chan One","navigationEndpoint":{"browseEndpoint":{"browseId":"UCone000000000000000000A"}}}]},
        "lengthText":{"runs":[{"text":"4:14"}]},"shortViewCountText":{"runs":[{"text":"3.2B views"}]},
        "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"style":"DEFAULT","text":{"runs":[{"text":"4:14"}]}}}]}},
      {"videoWithContextRenderer":{"videoId":"seedVideo01","headline":{"runs":[{"text":"Itself"}]}}},
      {"videoWithContextRenderer":{"videoId":"relatedVid2","headline":{"runs":[{"text":"Second"}]},
        "shortBylineText":{"runs":[{"text":"Chan Two"}]},
        "channelThumbnail":{"channelThumbnailWithLinkRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"UCtwo000000000000000000A"}}}},
        "lengthText":{"runs":[{"text":"12:00"}]},"shortViewCountText":{"runs":[{"text":"12K views"}]}}},
      {"videoWithContextRenderer":{"videoId":"liveVideo01","headline":{"runs":[{"text":"Live"}]},
        "shortViewCountText":{"runs":[{"text":"1.2K watching"}]},
        "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"style":"LIVE"}}]}},
      {"videoWithContextRenderer":{"videoId":"shortVideo1","headline":{"runs":[{"text":"Short"}]},
        "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"style":"SHORTS"}}]}}
     ]}}]}}}},
     "playerOverlays":{"playerOverlayRenderer":{"endScreen":{"watchNextEndScreenRenderer":{"results":[
      {"endScreenVideoRenderer":{"videoId":"relatedVid1","title":{"runs":[{"text":"First"}]},
        "shortBylineText":{"runs":[{"text":"Chan One"}]},"lengthInSeconds":254,
        "shortViewCountText":{"runs":[{"text":"3.2B views"}]},"publishedTimeText":{"runs":[{"text":"10 years ago"}]}}},
      {"endScreenVideoRenderer":{"videoId":"relatedVid3","title":{"runs":[{"text":"Third"}]},
        "shortBylineText":{"runs":[{"text":"Chan Three","navigationEndpoint":{"browseEndpoint":{"browseId":"UCthree00000000000000000"}}}]},
        "lengthInSeconds":95,"publishedTimeText":{"runs":[{"text":"3 weeks ago"}]}}}
     ]}}}}}
    """.trimIndent()

    @Test
    fun `m youtube's related list is read in order, completed from the end screen`() {
        val parsed = YouTubeDestinations.parse(JSONObject(mwebNext), 30, YouTubeDestinations.RELATED_RENDERERS)
        val related = RelatedLists.toRelated(parsed, "seedVideo01", now)
        assertEquals(listOf("relatedVid1", "relatedVid2", "relatedVid3"), related.map { it.videoId })
        val first = related[0]
        assertEquals("First", first.title)
        assertEquals("UCone000000000000000000A", first.channelId)
        assertEquals(254, first.durationSec)
        assertEquals(3_200_000_000L, first.viewCount)
        assertEquals("10 years ago", first.uploadedText)
        assertEquals(now - 10 * 365 * day, first.uploadedAt)
        val second = related[1]
        assertEquals("UCtwo000000000000000000A", second.channelId)
        assertEquals(720, second.durationSec)
        assertEquals(12_000L, second.viewCount)
        assertEquals(0L, second.uploadedAt)
        assertEquals(95, related[2].durationSec)
        assertEquals(now - 21 * day, related[2].uploadedAt)
    }

    @Test
    fun `topic pages read as before`() {
        // The same answer read as a topic page: m.youtube's renderers are not looked into there.
        val parsed = YouTubeDestinations.parse(JSONObject(mwebNext))
        assertTrue(parsed.isEmpty())
    }

    @Test
    fun `counts and ages in English`() {
        assertEquals(3_200_000_000L, RelatedLists.parseCount("3.2B views"))
        assertEquals(1_500_000L, RelatedLists.parseCount("1.5M views"))
        assertEquals(12_000L, RelatedLists.parseCount("12K views"))
        assertEquals(1_234L, RelatedLists.parseCount("1,234 views"))
        assertEquals(0L, RelatedLists.parseCount("No views"))
        assertEquals(now - 2 * 60 * 60 * 1000, RelatedLists.parseAgo("2 hours ago", now))
        assertEquals(now - 14 * day, RelatedLists.parseAgo("Streamed 2 weeks ago", now))
        assertEquals(now - 30 * day, RelatedLists.parseAgo("1 month ago", now))
        assertEquals(0L, RelatedLists.parseAgo("Premiered Dec 3", now))
    }

    @Test
    fun `the page's report is read without the video itself and duplicates`() {
        val json = """{"seed":"seedVideo01","items":[
            {"id":"relatedVid1","title":"First","channel":"Chan One","channelId":"UCone000000000000000000A","dur":254,"views":"3.2B views","age":"10 years ago"},
            {"id":"seedVideo01","title":"Itself"},
            {"id":"relatedVid1","title":"Again"},
            {"id":"relatedVid2","title":"Second","channel":"Chan Two","channelId":"","dur":0,"views":"","age":""},
            {"id":"bad"}]}"""
        val (seed, items) = RelatedLists.fromPage(json, now)!!
        assertEquals("seedVideo01", seed)
        assertEquals(listOf("relatedVid1", "relatedVid2"), items.map { it.videoId })
        assertEquals(3_200_000_000L, items[0].viewCount)
        assertEquals(now - 10 * 365 * day, items[0].uploadedAt)
        assertNull(RelatedLists.fromPage("""{"seed":"x","items":[]}""", now))
        assertNull(RelatedLists.fromPage("not json", now))
    }

    @Test
    fun `YouTube Music's radio is read in order without the song itself`() {
        val radio = """
        {"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
         {"tabRenderer":{"content":{"musicQueueRenderer":{"content":{"playlistPanelRenderer":{"contents":[
          {"playlistPanelVideoRenderer":{"videoId":"seedSong001","title":{"runs":[{"text":"Seed"}]}}},
          {"playlistPanelVideoRenderer":{"videoId":"radioSong01","title":{"runs":[{"text":"Con Calma"}]},
            "shortBylineText":{"runs":[{"text":"Daddy Yankee"}]},
            "longBylineText":{"runs":[{"text":"Daddy Yankee","navigationEndpoint":{"browseEndpoint":{"browseId":"UCXRloA7YFgCfd6sU2_Y12cA"}}},
              {"text":" \u2022 "},{"text":"3.2B views"},{"text":" \u2022 "},{"text":"15M likes"}]},
            "lengthText":{"runs":[{"text":"3:31"}]}}},
          {"playlistPanelVideoWrapperRenderer":{"primaryRenderer":{"playlistPanelVideoRenderer":{"videoId":"radioSong02",
            "title":{"runs":[{"text":"Wrapped"}]},"longBylineText":{"runs":[{"text":"Someone"}]},"lengthText":{"runs":[{"text":"1:02:03"}]}}}}},
          {"playlistPanelVideoRenderer":{"videoId":"radioSong01","title":{"runs":[{"text":"Again"}]}}}
         ]}}}}}}]}}}}}
        """.trimIndent()
        val songs = YouTubeMusicHome.parseRadio(JSONObject(radio), "seedSong001")
        assertEquals(listOf("radioSong01", "radioSong02"), songs.map { it.videoId })
        val s = songs[0]
        assertEquals("Con Calma", s.title)
        assertEquals("Daddy Yankee", s.artist)
        assertEquals("UCXRloA7YFgCfd6sU2_Y12cA", s.channelId)
        assertEquals(211, s.durationSec)
        assertEquals(3_200_000_000L, s.viewCount)
        assertEquals(MusicSource.RELATED, s.source)
        assertEquals("Someone", songs[1].artist)
        assertEquals(3723, songs[1].durationSec)
    }

    @Test
    fun `the log keeps what was shown and opened, and is cleared`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val log = RecLog(context, "rec_test.jsonl")
        log.clear()
        log.shown("relatedVid1", now, 3, 0, mapOf("rel" to 2.0, "pop" to 0.21428))
        log.shown("relatedVid2", now + 1, 3, 1, emptyMap())
        log.opened("relatedVid1", now + 5_000)
        log.flush()
        val (shown, opened) = RecLog(context, "rec_test.jsonl").read()
        assertEquals(listOf("relatedVid1", "relatedVid2"), shown.map { it.id })
        assertEquals(3, shown[0].generation)
        assertEquals(1, shown[1].position)
        assertEquals(0.214, shown[0].features.getValue("pop"), 1e-9)
        assertEquals(listOf("relatedVid1"), opened.map { it.id })
        assertEquals(1, RecLog(context, "rec_test.jsonl").read(since = now + 1).first.size)
        log.clear()
        assertTrue(RecLog(context, "rec_test.jsonl").read().first.isEmpty())
    }

    @Test
    fun `a playlist or album tile's playlist id`() {
        assertEquals("RDCLAK5uy_abc", YouTubeMusicHome.playlistIdOf(YtmItem(YtmKind.PLAYLIST, "T", "", "", playlistId = "RDCLAK5uy_abc")))
        assertEquals("PLxyz", YouTubeMusicHome.playlistIdOf(YtmItem(YtmKind.PLAYLIST, "T", "", "", browseId = "VLPLxyz")))
        assertEquals("OLAK5uy_q", YouTubeMusicHome.playlistIdOf(YtmItem(YtmKind.ALBUM, "A", "", "", playlistId = "OLAK5uy_q", browseId = "MPREb_1")))
        assertEquals("", YouTubeMusicHome.playlistIdOf(YtmItem(YtmKind.ALBUM, "A", "", "", browseId = "MPREb_1")))
        assertEquals("", YouTubeMusicHome.playlistIdOf(YtmItem(YtmKind.SONG, "S", "", "", videoId = "abcdefghijk", playlistId = "RDAMVMabc")))
    }

    @Test
    fun `a song's Related page gives its songs and similar artists`() {
        // The Related tab (MPTRt_...) has its shelves right under contents (shape of 21 Dec 2026).
        val page = """
        {"contents":{"sectionListRenderer":{"contents":[
         {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"You might also like"}]}}},"contents":[
          {"musicResponsiveListItemRenderer":{"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Ai Se Eu Te Pego","navigationEndpoint":{"watchEndpoint":{"videoId":"alsoLike001"}}}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Michel Teló","navigationEndpoint":{"browseEndpoint":{"browseId":"UCmichel0000000000000000"}}}]}}}]}},
          {"musicResponsiveListItemRenderer":{"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Bailando","navigationEndpoint":{"watchEndpoint":{"videoId":"alsoLike002"}}}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Enrique Iglesias"}]}}}]}}
         ]}},
         {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Similar artists"}]}}},"contents":[
          {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Carlos Baute"}]},"subtitle":{"runs":[{"text":"1.48M subscribers"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"UCA_Ap1bLQft4gt7ibW0rRMA","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}
         ]}}
        ]}}}
        """.trimIndent()
        val related = YouTubeMusicHome.relatedOf(YouTubeMusicHome.parse(JSONObject(page)))
        assertEquals(listOf("alsoLike001", "alsoLike002"), related.songs.map { it.videoId })
        assertEquals("Michel Teló", related.songs[0].artist)
        assertEquals(listOf("UCA_Ap1bLQft4gt7ibW0rRMA" to "Carlos Baute"), related.artists)
    }

    @Test
    fun `the radio names its song's Related page`() {
        val next = """
        {"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
         {"tabRenderer":{"title":"Up next"}},
         {"tabRenderer":{"title":"Lyrics","endpoint":{"browseEndpoint":{"browseId":"MPLYt_lyrics"}}}},
         {"tabRenderer":{"title":"Related","endpoint":{"browseEndpoint":{"browseId":"MPTRt_0XNX5s8uBvI"}}}}
        ]}}}}}
        """.trimIndent()
        assertEquals("MPTRt_0XNX5s8uBvI", YouTubeMusicHome.relatedPageOf(JSONObject(next)))
        assertEquals("", YouTubeMusicHome.relatedPageOf(JSONObject("{}")))
    }
}
