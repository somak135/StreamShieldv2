package com.example.data

import com.example.recommend.ChipVideo
import com.example.recommend.ForYouSource
import com.example.recommend.ForYouVideo
import com.example.recommend.MusicSong
import com.example.recommend.MusicSource
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Blocked channels and word filters (Settings → Filters, December 2026). The matching cases are
 * the same as shield.js's (tools/shield-js-test, "Blocked channels and word filters"): both must
 * hide the same videos. Robolectric only for org.json (the stored lists).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentFilterTest {

    private val words = listOf("Minecraft", "spoiler alert", "c++", "#ad", "кошка", "游戏", "हिन्दी", "don't", "💀")

    private val filter = ContentFilter(
        listOf(
            BlockedChannel("UCaaaaaaaaaaaaaaaaaaaaaa", "Same Name"),
            BlockedChannel("", "Handle Person", handle = "@HandleOnly"),
            BlockedChannel("", "Lone Name")
        ),
        words
    )

    /** Shared with shield.js's test (same titles, same answers). */
    private val titleCases = listOf(
        "MINECRAFT Let's Play" to true,
        "Minecrafting tips" to false,
        "Best minecraft-mods 2026" to true,
        "minecraft's secrets" to true,
        "Spoiler   Alert: the end" to true,
        "spoileralert" to false,
        "Learn C++ fast" to true,
        "ABC++ tricks" to false,
        "Great deal #ad" to true,
        "#adventure time" to false,
        "Моя КОШКА спит" to true,
        "Мои кошками" to false,
        "最好玩的游戏推荐" to true,
        "हिन्दी गाने" to true,
        "हिन्दीभाषी लोग" to false,
        "Don’t do this" to true,
        "the end 💀💀" to true,
        "𝐌𝐢𝐧𝐞𝐜𝐫𝐚𝐟𝐭 in bold" to true,
        "Ｍｉｎｅｃｒａｆｔ wide" to true,
        "A calm video" to false,
        "" to false
    )

    @Test
    fun `titles match whole words, any case, punctuation and script`() {
        for ((title, expected) in titleCases) {
            assertEquals(title, expected, filter.blocksTitle(title))
        }
    }

    @Test
    fun `channels match by id, handle, or name only when nothing else names them`() {
        assertTrue(filter.blocksChannel("UCaaaaaaaaaaaaaaaaaaaaaa", "anything"))
        // Another channel that happens to have the same name.
        assertFalse(filter.blocksChannel("UCbbbbbbbbbbbbbbbbbbbbbb", "Same Name"))
        // No id or handle: the name is all there is.
        assertTrue(filter.blocksChannel("", "same  name"))
        assertTrue(filter.blocksChannel("", "", "/@handleonly"))
        assertTrue(filter.blocksChannel("", "", "HANDLEONLY"))
        // Blocked by name alone: matched by name wherever it shows.
        assertTrue(filter.blocksChannel("UCcccccccccccccccccccccc", "Lone  NAME"))
        assertFalse(filter.blocksChannel("", "Same Name", "@other"))
        assertFalse(filter.blocksChannel("", ""))
        assertTrue(filter.blocks("UCdddddddddddddddddddddd", "Someone", "My minecraft house"))
    }

    @Test
    fun `nothing set filters nothing`() {
        assertTrue(ContentFilter.NONE.isEmpty)
        assertFalse(ContentFilter.NONE.blocks("UCaaaaaaaaaaaaaaaaaaaaaa", "Same Name", "Minecraft"))
        val list = listOf(feed("v1", "UCaaaaaaaaaaaaaaaaaaaaaa", "Minecraft"))
        assertTrue(ContentFilter.NONE.feed(list) === list)
    }

    @Test
    fun `every list the app draws leaves blocked and filtered videos out`() {
        val forYou = listOf(
            forYou("f1", "UCaaaaaaaaaaaaaaaaaaaaaa", "Some video"),
            forYou("f2", "UCeeeeeeeeeeeeeeeeeeeeee", "Minecraft build"),
            forYou("f3", "UCeeeeeeeeeeeeeeeeeeeeee", "Cooking")
        )
        assertEquals(listOf("f3"), filter.forYou(forYou).map { it.videoId })
        val feed = listOf(feed("s1", "UCaaaaaaaaaaaaaaaaaaaaaa", "Upload"), feed("s2", "UCeeeeeeeeeeeeeeeeeeeeee", "Upload"))
        assertEquals(listOf("s2"), filter.feed(feed).map { it.videoId })
        val chips = listOf(
            ChipVideo("c1", "Spoiler alert!", "UCeeeeeeeeeeeeeeeeeeeeee", "X", 60, ""),
            ChipVideo("c2", "Fine", "", "Lone Name", 60, ""),
            ChipVideo("c3", "Fine", "UCeeeeeeeeeeeeeeeeeeeeee", "X", 60, "")
        )
        assertEquals(listOf("c3"), filter.chipVideos(chips).map { it.videoId })
        val watched = listOf(
            WatchedVideo("w1", "Old", "UCaaaaaaaaaaaaaaaaaaaaaa", "Same Name", 60, 0, 1f, 0L, 2, false),
            WatchedVideo("w2", "Old", "UCeeeeeeeeeeeeeeeeeeeeee", "X", 60, 0, 1f, 0L, 2, false)
        )
        assertEquals(listOf("w2"), filter.watched(watched).map { it.videoId })
        val songs = listOf(
            MusicSong("m1", "游戏 theme", "Artist", "UCeeeeeeeeeeeeeeeeeeeeee", 200, 0, 0, false, MusicSource.UP_NEXT),
            MusicSong("m2", "Song", "Lone Name", "", 200, 0, 0, false, MusicSource.UP_NEXT),
            MusicSong("m3", "Song", "Artist", "UCeeeeeeeeeeeeeeeeeeeeee", 200, 0, 0, false, MusicSource.UP_NEXT)
        )
        assertEquals(listOf("m3"), filter.songs(songs).map { it.videoId })
    }

    @Test
    fun `the Shorts tab's start leaves blocked channels out`() {
        val now = 1_000_000_000_000L
        val feed = listOf(
            FeedItemEntity("short000001", "UCaaaaaaaaaaaaaaaaaaaaaa", "Same Name", "A Short", now - 1000, 0, isShort = true),
            FeedItemEntity("short000002", "UCeeeeeeeeeeeeeeeeeeeeee", "X", "Another Short", now - 2000, 0, isShort = true)
        )
        assertEquals(listOf("short000002"), com.example.ui.ShortsTab.startQueue(filter.feed(feed), emptySet(), emptySet(), now))
    }

    @Test
    fun `words are cleaned and stored without duplicates`() {
        assertEquals("spoiler alert", ContentFilter.cleanWord("  spoiler \t alert "))
        assertNull(ContentFilter.cleanWord("   "))
        assertNull(ContentFilter.cleanWord("\"\""))
        assertNull(ContentFilter.cleanWord("x".repeat(ContentFilter.MAX_WORD_LENGTH + 1)))
        val stored = ContentFilter.wordsFromJson(JSONArray(listOf("Minecraft", "minecraft", "ＭＩＮＥＣＲＡＦＴ", " ", "cats")).toString())
        assertEquals(listOf("Minecraft", "cats"), stored)
        assertEquals(stored, ContentFilter.wordsFromJson(ContentFilter.wordsToJson(stored)))
    }

    @Test
    fun `blocked channels survive their JSON, bad entries are skipped`() {
        val channels = listOf(
            BlockedChannel("UCaaaaaaaaaaaaaaaaaaaaaa", "Same Name", at = 5L),
            BlockedChannel("", "Handle Person", handle = "@HandleOnly", at = 6L),
            BlockedChannel("", "Lone Name", at = 7L)
        )
        assertEquals(channels, ContentFilter.channelsFromJson(ContentFilter.channelsToJson(channels)))
        val messy = """[{"id":"UCaaaaaaaaaaaaaaaaaaaaaa","name":"A"},{"id":"UCaaaaaaaaaaaaaaaaaaaaaa","name":"twice"},
            {"id":"not a channel","name":""},{"name":"  "},7,{"id":"","name":"By name"}]"""
        val read = ContentFilter.channelsFromJson(messy)
        assertEquals(listOf("UCaaaaaaaaaaaaaaaaaaaaaa", "by name"), read.map { it.key })
        assertEquals(emptyList<BlockedChannel>(), ContentFilter.channelsFromJson("not json"))
        assertEquals("@handleonly", BlockedChannel("", "", "/@HandleOnly").key)
    }

    private fun forYou(id: String, channel: String, title: String) =
        ForYouVideo(id, title, channel, "Name $channel", 60, 0, 0, "", false, ForYouSource.RELATED)

    private fun feed(id: String, channel: String, title: String) =
        FeedItemEntity(id, channel, "Name $channel", title, 0L, 0L)
}
