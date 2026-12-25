package com.example.imports

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.imports.ImportSniffer.Kind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

/** Files are told apart by their bytes alone: wrong names and extensions change nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportSnifferTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun kind(bytes: ByteArray) = ImportSniffer.sniff(bytes.copyOf(minOf(bytes.size, ImportSniffer.HEAD_BYTES)), minOf(bytes.size, ImportSniffer.HEAD_BYTES))
    private fun kind(text: String) = kind(text.toByteArray())

    @Test
    fun `every fixture is recognised by its first bytes`() {
        val np = ImportFixtures.newPipeDb(File(context.cacheDir, "sniff.db"), "import/newpipe_schema_9.sql", 9)
        assertEquals(Kind.ZIP, kind(ImportFixtures.takeoutZipEn()))
        assertEquals(Kind.SQLITE, kind(np.readBytes()))
        assertEquals(Kind.JSON_ARRAY, kind(ImportFixtures.takeoutHistoryEn))
        assertEquals(Kind.JSON_ARRAY, kind("  \n" + ImportFixtures.takeoutLikes))
        assertEquals(Kind.JSON_OBJECT, kind(ImportFixtures.libreTube))
        assertEquals(Kind.JSON_OBJECT, kind(ImportFixtures.newPipeSubscriptions))
        assertEquals(Kind.JSON_OBJECT, kind(ImportFixtures.freeTubeProfiles))
        assertEquals(Kind.HTML, kind(ImportFixtures.takeoutHistoryHtml))
        assertEquals(Kind.OPML, kind(ImportFixtures.subscriptionsOpml))
        assertEquals(Kind.OPML, kind("<?xml version=\"1.0\"?>\n" + ImportFixtures.subscriptionsOpml))
        assertEquals(Kind.CSV, kind(ImportFixtures.subscriptionsEn))
        assertEquals(Kind.CSV, kind(ImportFixtures.subscriptionsDe))
        assertEquals(Kind.CSV, kind(ImportFixtures.subscriptionsZh))
        assertEquals(Kind.CSV, kind(ImportFixtures.playlistTwoBlocks))
        val gz = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(1) } }.toByteArray()
        assertEquals(Kind.GZIP, kind(gz))
        assertEquals(Kind.UNKNOWN, kind(byteArrayOf(0xAC.toByte(), 0xED.toByte(), 0, 5, 0x73, 0x72)))
        assertEquals(Kind.UNKNOWN, kind(""))
        assertEquals(Kind.UNKNOWN, kind("just some words"))
    }

    @Test
    fun `wrong names do not matter`() {
        fun read(bytes: ByteArray, name: String) = ImportCollector().also {
            ImportScanner(context.cacheDir).read(ByteArrayInputStream(bytes), name, it)
            runBlocking { it.finish() }
        }
        assertEquals(2, read(ImportFixtures.takeoutZipEn(), "notes.txt").history.size)
        val np = ImportFixtures.newPipeDb(File(context.cacheDir, "sniff2.db"), "import/newpipe_schema_9.sql", 9)
        assertEquals(1, read(np.readBytes(), "holiday.jpg").subscriptions.size)
        assertEquals(2, read(ImportFixtures.subscriptionsEn.toByteArray(), "watch-history.json").subscriptions.size)
        assertEquals(2, read(ImportFixtures.freeTubeProfiles.toByteArray(), "export.csv").subscriptions.size)
        assertEquals(3, read(ImportFixtures.libreTube.toByteArray(), "backup.db").history.size)
    }
}
