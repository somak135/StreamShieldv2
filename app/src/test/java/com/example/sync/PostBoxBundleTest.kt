package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The post box the app sets up ([CloudflareSetup]) is the one in sync/server: its modules in
 * assets/postbox are the files of sync/server/src (line endings aside), and the names, date and
 * schedule match sync/server/wrangler.toml. After changing the post box: copy the .js files of its src
 * into app/src/main/assets/postbox (LF line endings).
 */
class PostBoxBundleTest {
    private val app = File(".").absoluteFile
    private val server = File(app, "../sync/server").canonicalFile

    private fun read(f: File) = f.readText().replace("\r\n", "\n")

    @Test
    fun `assets postbox holds exactly the post box's modules, unchanged`() {
        val src = File(server, "src").listFiles { f -> f.name.endsWith(".js") }!!.map { it.name }.sorted()
        assertEquals(src, CloudflareSetup.MODULE_FILES.sorted())
        assertEquals("index.js", CloudflareSetup.MODULE_FILES.first())
        val assets = File(app, "src/main/assets/postbox")
        assertEquals(src, assets.listFiles()!!.map { it.name }.sorted())
        for (name in src) {
            assertEquals("assets/postbox/$name differs from sync/server/src/$name", read(File(server, "src/$name")), read(File(assets, name)))
        }
    }

    @Test
    fun `the setup's names, date and schedule are wrangler toml's`() {
        val toml = read(File(server, "wrangler.toml"))
        assertTrue(toml.contains("name = \"${CloudflareSetup.NAME}\""))
        assertTrue(toml.contains("main = \"src/${CloudflareSetup.MODULE_FILES.first()}\""))
        assertTrue(toml.contains("compatibility_date = \"${CloudflareSetup.COMPATIBILITY_DATE}\""))
        assertTrue(toml.contains("binding = \"${CloudflareSetup.BINDING}\""))
        assertTrue(toml.contains("database_name = \"${CloudflareSetup.NAME}\""))
        assertTrue(toml.contains("crons = [\"${CloudflareSetup.CRON}\"]"))
    }
}
