package com.example.ui

import com.example.sync.SyncGuide
import com.example.update.UpdateRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The step-by-step guides the Settings pages Sync, Ask and Backup & restore link to ([Guides]) are
 * whole files in the repository's docs folder on main, so the links never lead to a 404 once the
 * branch is pushed.
 */
class GuidesTest {
    private val root = File(".").absoluteFile.let { File(it, "..").canonicalFile }

    @Test
    fun `each guide link names a file in docs on main`() {
        assertEquals(setOf(Guides.SYNC, Guides.ASK, Guides.BACKUP), Guides.FILES.keys)
        assertEquals(SyncGuide.URL, Guides.SYNC)
        for ((url, name) in Guides.FILES) {
            assertEquals("${UpdateRule.REPO}/blob/main/docs/$name", url)
            assertTrue("$url has an anchor: the guide rows open whole files", '#' !in url)
        }
    }

    @Test
    fun `every guide file is in docs`() {
        val missing = Guides.FILES.values.filterNot { File(root, "docs/$it").isFile }
        assertTrue("Missing from ${File(root, "docs")}: $missing (the Settings guide rows would open a 404)", missing.isEmpty())
    }
}
