package com.example.imports

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SubscriptionEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

/** "Export subscriptions for NewPipe" writes exactly what NewPipe's strict reader takes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NewPipeExportTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val subs = listOf(
        SubscriptionEntity(ImportFixtures.VERITASIUM, "Veritasium", 1L, 0L, false),
        SubscriptionEntity(ImportFixtures.KURZGESAGT, "Kurzgesagt – In a Nutshell", 2L, 0L, false),
        SubscriptionEntity(ImportFixtures.BLUE_BROWN, "3Blue1Brown \"math\"", 3L, 0L, false)
    )

    /**
     * NewPipe's reader is kotlinx.serialization with unknown keys refused: `subscriptions` (required)
     * plus the optional `app_version` / `app_version_int`, and items of exactly `service_id` (number),
     * `url` and `name` (strings). This check refuses anything else, as it would.
     */
    private fun strictlyNewPipe(json: String): List<Triple<Int, String, String>> {
        val root = JSONObject(json)
        val keys = root.keys().asSequence().toSet()
        assertTrue("unknown top-level keys: $keys", keys.all { it in setOf("subscriptions", "app_version", "app_version_int") })
        assertTrue(keys.contains("subscriptions"))
        assertTrue(root.get("app_version") is String)
        assertTrue(root.get("app_version_int") is Int)
        val list = root.getJSONArray("subscriptions")
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            assertEquals(setOf("service_id", "url", "name"), o.keys().asSequence().toSet())
            assertTrue(o.get("service_id") is Int)
            Triple(o.getInt("service_id"), o.getString("url"), o.getString("name"))
        }
    }

    @Test
    fun `the file has NewPipe's keys and nothing else`() {
        val items = strictlyNewPipe(NewPipeExport.subscriptionsJson(subs))
        assertEquals(3, items.size)
        assertTrue(items.all { it.first == 0 })
        // FreeTube takes the id from exactly this form.
        assertEquals("https://www.youtube.com/channel/${ImportFixtures.BLUE_BROWN}", items[0].second)
        assertEquals("3Blue1Brown \"math\"", items[0].third)
        assertTrue(NewPipeExport.defaultFileName(0L).matches(Regex("newpipe_subscriptions_\\d{12}\\.json")))
    }

    @Test
    fun `the export reads back as the same subscriptions`() {
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(NewPipeExport.subscriptionsJson(subs).toByteArray()), "x.json", c)
        runBlocking { c.finish() }
        assertEquals(subs.associate { it.channelId to it.name }, c.subscriptions.toMap())
        assertEquals(listOf(ImportSource.NEWPIPE), c.sources.toList())
    }

    @Test
    fun `NewPipe's own sample reads, and ours has its shape`() {
        // The shape of NewPipe's test file (app/src/test/resources/import_export_test.json).
        val sample = """{"app_version":"0.11.6","app_version_int":47,"subscriptions":[
            {"service_id":0,"url":"https://www.youtube.com/channel/UC7cs8q-gJRlGwj4A8OmCmXg","name":"Alex Ho"}]}"""
        strictlyNewPipe(sample)
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(sample.toByteArray()), "import_export_test.json", c)
        assertEquals(mapOf("UC7cs8q-gJRlGwj4A8OmCmXg" to "Alex Ho"), c.subscriptions.toMap())
    }
}
