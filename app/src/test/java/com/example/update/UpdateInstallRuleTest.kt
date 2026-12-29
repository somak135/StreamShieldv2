package com.example.update

import android.app.DownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How each Android version gets from the downloaded update to Android's installer ([UpdateInstallRule]). */
class UpdateInstallRuleTest {

    @Test
    fun `each Android version has its way to the installer`() {
        assertEquals(InstallRoute.OPEN_FILE, UpdateInstallRule.route(24))
        assertEquals(InstallRoute.OPEN_FILE, UpdateInstallRule.route(25))
        // Never Android's Downloads screen: refused on Android 13 and 17 (it passes the app as the asker).
        for (sdk in 26..37) assertEquals("API $sdk", InstallRoute.FILES_APP, UpdateInstallRule.route(sdk))
    }

    @Test
    fun `the public Download folder only where no storage permission is needed`() {
        for (sdk in 24..28) assertEquals("API $sdk", UpdateDestination.APP_DOWNLOADS, UpdateInstallRule.destination(sdk))
        for (sdk in 29..37) assertEquals("API $sdk", UpdateDestination.PUBLIC_DOWNLOADS, UpdateInstallRule.destination(sdk))
        assertEquals("primary:Download", UpdateInstallRule.folderDocumentId(33, "com.x"))
        assertEquals("primary:Android/data/com.x/files/Download", UpdateInstallRule.folderDocumentId(28, "com.x"))
    }

    @Test
    fun `a Download complete notification only where its tap installs`() {
        assertTrue(UpdateInstallRule.notifyWhenDone(25))
        // Android 8+ refuse the install from it without a word (experiment E1, and Android 17).
        for (sdk in 26..37) assertFalse("API $sdk", UpdateInstallRule.notifyWhenDone(sdk))
    }

    @Test
    fun `the card says what to tap on each version`() {
        assertEquals("FTATube-60.apk", UpdateInstallRule.fileName(60))
        assertEquals("FTATube 60", UpdateInstallRule.title(60))
        assertEquals("Downloaded. Tap Open Files, then FTATube-60.apk in Download, then Update.", UpdateInstallRule.readyNote(37, 60, "FTATube-60.apk"))
        assertEquals(
            "Downloaded. Tap Open Files, then FTATube-60-1.apk in Download, then Update.",
            UpdateInstallRule.readyNote(31, 60, "FTATube-60-1.apk")
        )
        assertEquals(
            "Downloaded. Tap Open Files, then FTATube-60.apk in the folder it opens, then Update.",
            UpdateInstallRule.readyNote(27, 60, "")
        )
        assertEquals("Downloaded. Tap Install, then Install in Android's screen.", UpdateInstallRule.readyNote(24, 60))
        // Where not to open it, and what Android should ask (review of 18b0c68, U2 and U5).
        for (sdk in 26..37) {
            assertTrue("API $sdk", UpdateInstallRule.readyHint(sdk).contains("Downloads list"))
            assertTrue("API $sdk", UpdateInstallRule.readyHint(sdk).contains("update this app"))
        }
        assertEquals("Android should ask to update this app; if it asks to install a new one, cancel.", UpdateInstallRule.readyHint(24))
        assertEquals("Open Files", UpdateInstallRule.buttonLabel(35))
        assertEquals("Open Files", UpdateInstallRule.buttonLabel(30))
        assertEquals("Install", UpdateInstallRule.buttonLabel(25))
        assertTrue(UpdateInstallRule.beforeNote(35).contains("Files"))
        assertTrue(UpdateInstallRule.beforeNote(30).contains("Files"))
        // Never the browser, and never a promise the app installs by itself.
        for (sdk in 24..37) {
            val notes = UpdateInstallRule.beforeNote(sdk) + UpdateInstallRule.readyNote(sdk, 60)
            assertFalse(notes.contains("browser"))
        }
    }

    @Test
    fun `failures map to the card's problems`() {
        assertEquals(UpdateProblem.NO_SPACE, UpdateInstallRule.problemOf(DownloadManager.ERROR_INSUFFICIENT_SPACE))
        assertEquals(UpdateProblem.NO_STORAGE, UpdateInstallRule.problemOf(DownloadManager.ERROR_DEVICE_NOT_FOUND))
        assertEquals(UpdateProblem.DOWNLOAD_FAILED, UpdateInstallRule.problemOf(404))
        assertEquals(UpdateProblem.DOWNLOAD_FAILED, UpdateInstallRule.problemOf(DownloadManager.ERROR_HTTP_DATA_ERROR))
    }

    @Test
    fun `progress uses the published size when Android does not know the total`() {
        assertEquals(0.5f, UpdateInstallRule.fraction(50, 100, 999), 0.0001f)
        assertEquals(0.25f, UpdateInstallRule.fraction(25, -1, 100), 0.0001f)
        assertEquals(0f, UpdateInstallRule.fraction(0, -1, 100), 0.0001f)
        assertEquals(1f, UpdateInstallRule.fraction(200, -1, 100), 0.0001f)
        assertEquals(0f, UpdateInstallRule.fraction(10, -1, 0), 0.0001f)
    }
}
