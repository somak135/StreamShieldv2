package com.example.recommend

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reading YouTube Music's Explore pages (shapes from the live site, 21 Dec 2026; values made up). */
// SDK 35 like the other Robolectric tests: SDK 36 needs Java 21, the build runs Java 17.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YouTubeMusicHomeTest {

    private fun page(sections: String, header: String = "") = JSONObject(
        """{"responseContext":{"visitorData":"visitor1"},$header
        "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$sections]}}}}]}}}"""
    )

    private val explore = page(
        """
        {"gridRenderer":{"items":[
          {"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"New releases"}]},
            "iconStyle":{"icon":{"iconType":"MUSIC_NEW_RELEASE"}},"clickCommand":{"browseEndpoint":{"browseId":"FEmusic_new_releases"}}}},
          {"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"Charts"}]},
            "iconStyle":{"icon":{"iconType":"TRENDING_UP"}},"clickCommand":{"browseEndpoint":{"browseId":"FEmusic_charts","params":"chartsParams"}}}}
        ]}},
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"New albums & singles"}]},
            "moreContentButton":{"buttonRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"FEmusic_new_releases_albums"}}}}}},
          "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Album one"}]},"subtitle":{"runs":[{"text":"Album • Artist"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREalbum1","browseEndpointContextSupportedConfigs":
              {"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}}]}},
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Moods & genres"}]}}},
          "contents":[{"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"Chill"}]},"solid":{"leftStripeColor":4288988671},
            "clickCommand":{"browseEndpoint":{"browseId":"FEmusic_moods_and_genres_category","params":"chillParams"}}}}]}},
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Trending"}]},
            "moreContentButton":{"buttonRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"VLOLAKtrending"}}}}}},
          "contents":[{"musicResponsiveListItemRenderer":{"customIndexColumn":{"musicCustomIndexColumnRenderer":{"text":{"runs":[{"text":"1"}]}}},
            "flexColumns":[
              {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Hit song","navigationEndpoint":{"watchEndpoint":{"videoId":"hitSong0001"}}}]}}},
              {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Singer"}]}}}],
            "playlistItemData":{"videoId":"hitSong0001"}}}]}},
        {"musicShelfRenderer":{"subheaders":[]}}
        """
    )

    @Test
    fun exploreButtonsAreReadWithTheirIconsAndPages() {
        val p = YouTubeMusicHome.parse(explore)
        val top = p.shelves.first()
        assertTrue(top.grid)
        assertEquals(listOf("New releases", "Charts"), top.buttons.map { it.title })
        assertEquals("MUSIC_NEW_RELEASE", top.buttons[0].icon)
        assertEquals("FEmusic_charts", top.buttons[1].browseId)
        assertEquals("chartsParams", top.buttons[1].params)
    }

    @Test
    fun shelvesKeepTheirMoreLinkAndMoodColours() {
        val p = YouTubeMusicHome.parse(explore)
        val albums = p.shelves.first { it.title == "New albums & singles" }
        assertEquals(YtmLink("FEmusic_new_releases_albums", ""), albums.more)
        assertEquals(YtmKind.ALBUM, albums.items.single().kind)
        val moods = p.shelves.first { it.title == "Moods & genres" }
        assertNull(moods.more)
        assertTrue(moods.items.isEmpty())
        assertEquals(4288988671L, moods.buttons.single().stripeColor)
        assertEquals("chillParams", moods.buttons.single().params)
    }

    @Test
    fun chartRowsKeepTheirRankAndEmptyListsAreSkipped() {
        val p = YouTubeMusicHome.parse(explore)
        val trending = p.shelves.first { it.title == "Trending" }
        assertTrue(trending.rows)
        assertEquals("1", trending.items.single().rank)
        assertEquals("hitSong0001", trending.items.single().videoId)
        assertEquals("VLOLAKtrending", trending.more?.browseId)
        // The empty musicShelfRenderer (Charts' country menu) is not a shelf.
        assertEquals(4, p.shelves.size)
    }

    @Test
    fun aPageUnderExploreHasItsTitleAndGrid() {
        val p = YouTubeMusicHome.parse(
            page(
                """{"gridRenderer":{"header":{"gridHeaderRenderer":{"title":{"runs":[{"text":"Spotlight"}]}}},"items":[
                  {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Coffee Shop Blend"}]},"subtitle":{"runs":[{"text":"Playlist"}]},
                    "navigationEndpoint":{"browseEndpoint":{"browseId":"VLRDCLAKcoffee","browseEndpointContextSupportedConfigs":
                      {"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}]}}""",
                header = """"header":{"musicHeaderRenderer":{"title":{"runs":[{"text":"Coffee shop blends"}]}}},"""
            )
        )
        assertEquals("Coffee shop blends", p.title)
        val grid = p.shelves.single()
        assertTrue(grid.grid)
        assertEquals("Spotlight", grid.title)
        val item = grid.items.single()
        assertEquals(YtmKind.PLAYLIST, item.kind)
        assertEquals("https://music.youtube.com/playlist?list=RDCLAKcoffee", YouTubeMusicHome.urlFor(item, "https://music.youtube.com"))
    }

    @Test
    fun theHomeStillReadsAsBefore() {
        val p = YouTubeMusicHome.parse(
            page(
                """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Quick picks"}]}}},
                  "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Mix"}]},
                    "navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"RDmix"}}}}]}}"""
            )
        )
        assertEquals("", p.title)
        val shelf = p.shelves.single()
        assertEquals(YtmKind.PLAYLIST, shelf.items.single().kind)
        assertTrue(shelf.buttons.isEmpty())
        assertNull(shelf.more)
        assertNotNull(YouTubeMusicHome.restore(YouTubeMusicHome.save(YtmHomeState(shelves = p.shelves))))
    }

    @Test
    fun searchSuggestionsAreReadFromTheLiveAnswer() {
        // music/get_search_suggestions for "dua", signed out, 25 Dec 2026 (tracking values and
        // the visitor's context taken out): six text suggestions, then artist and song rows.
        val root = JSONObject(javaClass.classLoader!!.getResource("search/ytm_suggestions_dua.json")!!.readText())
        assertEquals(
            listOf("dua lipa", "duality slipknot", "dua lipa training season", "duality", "dua lipa levitating", "dua lipa elton john"),
            YouTubeMusicHome.parseSuggestions(root)
        )
    }

    @Test
    fun searchSuggestionsWithoutAQueryUseTheirText() {
        val root = JSONObject(
            """{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[
              {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"abb","bold":true},{"text":"a gold"}]}}},
              {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"abba gold"}]},"navigationEndpoint":{"searchEndpoint":{"query":"abba gold"}}}},
              {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":" "}]}}},
              {"musicResponsiveListItemRenderer":{"flexColumns":[]}}]}}]}"""
        )
        assertEquals(listOf("abba gold"), YouTubeMusicHome.parseSuggestions(root))
        assertTrue(YouTubeMusicHome.parseSuggestions(JSONObject("{}")).isEmpty())
    }
}
