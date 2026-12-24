package com.example.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** notice.json (the contract shared with the extension): reading it and which notice the app shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReleaseNoticeTest {

    private val file = """
        {"notices":[
          {"id":"2026-12-20-downloads","text":"Downloads fail since YouTube's change.  A fix is coming.","platform":"app","fixedIn":48,"until":"2027-01-31","colour":"red"},
          {"id":"ext-only","text":"The extension needs a reload.","platform":"extension"},
          {"id":"everyone","text":"Sign-in prompts are harmless."}
        ]}
    """.trimIndent()

    @Test
    fun `the file is read with its optional fields, and unknown ones are ignored`() {
        val notices = NoticeRule.parse(file)
        assertEquals(listOf("2026-12-20-downloads", "ext-only", "everyone"), notices.map { it.id })
        val first = notices[0]
        // Runs of spaces are folded: the card shows plain sentences.
        assertEquals("Downloads fail since YouTube's change. A fix is coming.", first.text)
        assertEquals("app", first.platform)
        assertEquals(48, first.fixedIn)
        assertEquals("2027-01-31", first.until)
        // Missing optional fields: for everyone, no version, no last day.
        assertEquals(ReleaseNotice("everyone", "Sign-in prompts are harmless."), notices[2])
    }

    @Test
    fun `a missing or broken file, or a notice without id or text, gives nothing`() {
        assertTrue(NoticeRule.parse("").isEmpty())
        assertTrue(NoticeRule.parse("<html>404</html>").isEmpty())
        assertTrue(NoticeRule.parse("{}").isEmpty())
        assertTrue(NoticeRule.parse("""{"notices":"soon"}""").isEmpty())
        val some = NoticeRule.parse(
            """{"notices":[{"text":"no id"},{"id":"no-text"},{"id":"","text":"x"},{"id":"ok","text":"fine"},42]}"""
        )
        assertEquals(listOf("ok"), some.map { it.id })
    }

    @Test
    fun `an unreadable until skips the notice, an odd fixedIn is ignored`() {
        val notices = NoticeRule.parse(
            """{"notices":[
                {"id":"a","text":"x","until":"next week"},
                {"id":"b","text":"x","fixedIn":"48"},
                {"id":"c","text":"x","fixedIn":47.5},
                {"id":"d","text":"x","fixedIn":-3,"platform":"ALL"}
            ]}"""
        )
        assertEquals(listOf("b", "c", "d"), notices.map { it.id })
        assertEquals(48, notices[0].fixedIn)
        assertEquals(0, notices[1].fixedIn)
        assertEquals(0, notices[2].fixedIn)
        assertEquals("all", notices[2].platform)
    }

    @Test
    fun `long text is cut`() {
        val long = "word ".repeat(200)
        val n = NoticeRule.parse("""{"notices":[{"id":"long","text":"$long"}]}""").single()
        assertEquals(NoticeRule.MAX_TEXT, n.text.length)
    }

    @Test
    fun `a notice is for the app, for builds older than its fix, until its last day`() {
        val n = ReleaseNotice("x", "t", platform = "app", fixedIn = 48, until = "2027-01-31")
        assertTrue(NoticeRule.appliesToApp(n, installedCode = 47, today = "2027-01-31"))
        assertFalse(NoticeRule.appliesToApp(n, installedCode = 48, today = "2027-01-01"))
        assertFalse(NoticeRule.appliesToApp(n, installedCode = 47, today = "2027-02-01"))
        assertTrue(NoticeRule.appliesToApp(n.copy(platform = "all"), 47, "2027-01-01"))
        assertFalse(NoticeRule.appliesToApp(n.copy(platform = "extension"), 47, "2027-01-01"))
        assertFalse(NoticeRule.appliesToApp(n.copy(platform = "ios"), 47, "2027-01-01"))
        assertTrue(NoticeRule.appliesToApp(ReleaseNotice("y", "t"), 900, "2030-12-31"))
    }

    @Test
    fun `the first notice that applies and was not dismissed is shown`() {
        val notices = NoticeRule.parse(file)
        assertEquals("2026-12-20-downloads", NoticeRule.pick(notices, 46, "2026-12-24", emptyList())?.id)
        // Dismissed: the next one for the app (the extension's is skipped).
        assertEquals("everyone", NoticeRule.pick(notices, 46, "2026-12-24", listOf("2026-12-20-downloads"))?.id)
        // Fixed in this build.
        assertEquals("everyone", NoticeRule.pick(notices, 48, "2026-12-24", emptyList())?.id)
        assertNull(NoticeRule.pick(notices, 48, "2026-12-24", listOf("everyone")))
    }

    @Test
    fun `the list kept between starts reads back the same`() {
        val notices = NoticeRule.parse(file)
        assertEquals(notices, NoticeRule.parse(NoticeRule.toJson(notices)))
        assertTrue(NoticeRule.today().matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
    }
}
