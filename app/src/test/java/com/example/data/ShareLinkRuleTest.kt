package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Links shared from YouTube's menu (pure Kotlin, no Android). */
class ShareLinkRuleTest {

    @Test
    fun `channel pages get the normal YouTube address`() {
        assertEquals("https://www.youtube.com/@veritasium", ShareLinkRule.canonical("https://m.youtube.com/@veritasium"))
        assertEquals(
            "https://www.youtube.com/@veritasium/videos",
            ShareLinkRule.canonical("https://m.youtube.com/@veritasium/videos?app=m&persist_app=1#menu")
        )
        assertEquals(
            "https://www.youtube.com/channel/UCHnyfMqiRRG1u-2MsSQLbXA",
            ShareLinkRule.canonical("https://youtube.com/channel/UCHnyfMqiRRG1u-2MsSQLbXA")
        )
    }

    @Test
    fun `only the video, playlist and search are kept`() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc123def45",
            ShareLinkRule.canonical("https://m.youtube.com/watch?v=abc123def45&t=463s&pp=ygUEbG9maQ%3D%3D")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc123def45&list=PL1",
            ShareLinkRule.canonical("https://m.youtube.com/watch?v=abc123def45&list=PL1&index=3")
        )
        assertEquals("https://www.youtube.com/playlist?list=PL1", ShareLinkRule.canonical("https://m.youtube.com/playlist?list=PL1&si=xyz"))
        assertEquals(
            "https://www.youtube.com/results?search_query=lofi+girl&sp=EgIQAg%3D%3D",
            ShareLinkRule.canonical("https://m.youtube.com/results?search_query=lofi+girl&sp=EgIQAg%3D%3D")
        )
        assertEquals("https://www.youtube.com/", ShareLinkRule.canonical("https://m.youtube.com/?app=m"))
    }

    @Test
    fun `YouTube Music and other sites`() {
        assertEquals(
            "https://music.youtube.com/watch?v=abc123def45&list=RDAMVMabc123def45",
            ShareLinkRule.canonical("https://music.youtube.com/watch?v=abc123def45&list=RDAMVMabc123def45&si=1")
        )
        assertEquals("https://example.com/a?b=1#c", ShareLinkRule.canonical("https://example.com/a?b=1#c"))
        assertEquals("not a link", ShareLinkRule.canonical("not a link"))
    }
}
