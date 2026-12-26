package com.example.sync

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The "Learn more" links of Settings → Sync ([SyncGuide]) and of the extension's Sync page point at
 * sections that docs/SYNC.md has: GitHub makes a heading's anchor from its words (lower case,
 * punctuation dropped, spaces to dashes).
 */
class SyncGuideTest {
    private val root = File(".").absoluteFile.let { File(it, "..").canonicalFile }
    private val guide = File(root, "docs/SYNC.md")

    private fun anchors(): Set<String> = guide.readLines()
        .filter { it.startsWith("## ") || it.startsWith("# ") }
        .map { h -> h.trimStart('#').trim().lowercase().replace(Regex("[^a-z0-9 _-]"), "").replace(' ', '-') }
        .toSet()

    @Test
    fun `every section the app links to is in the guide`() {
        assertTrue(guide.isFile)
        assertTrue(SyncGuide.URL.endsWith("/blob/main/docs/SYNC.md"))
        val have = anchors()
        for (link in listOf(SyncGuide.SET_UP, SyncGuide.ADD_PHONE, SyncGuide.ADD_COMPUTER, SyncGuide.POST_BOX)) {
            val anchor = link.substringAfter('#')
            assertTrue("$anchor is not a heading of docs/SYNC.md ($have)", anchor in have)
        }
    }

    @Test
    fun `the extension's links are in the guide too`() {
        val page = File(root, "extension/src/library/library.js").readText()
        assertTrue(page.contains("'${SyncGuide.URL}'"))
        val used = Regex("SYNC_GUIDE \\+ '#([a-z0-9-]+)'").findAll(page).map { it.groupValues[1] }.toList()
        assertTrue(used.isNotEmpty())
        used.forEach { assertTrue("$it is not a heading of docs/SYNC.md", it in anchors()) }
    }

    @Test
    fun `the guide quotes the not-a-code message as the app shows it`() {
        val shown = SyncController.NOT_A_CODE.trimEnd('.')
        assertTrue("docs/SYNC.md should quote \"$shown\"", guide.readText().contains("\"$shown\""))
    }
}
