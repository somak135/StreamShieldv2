package com.example.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app holds no install permission (28 Dec 2026): Google Play Protect blocked new builds
 * holding REQUEST_INSTALL_PACKAGES as a "Harmful app" (every one with the silent install
 * `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` + UPDATE_PACKAGES_WITHOUT_USER_ACTION, and 2 of
 * 3 fresh files where Android always asked), and scanned every build without it as safe. The
 * update goes through Android's DownloadManager and the Files app
 * instead (AppUpdater). Read from the source tree, comments left out; UpdateSafetyTest reads the
 * merged manifest, and the "Build APK" workflow checks the built APK as well.
 */
class UpdateNoInstallPermissionTest {
    private val main = File(".").absoluteFile.let { File(it, "src/main").canonicalFile }

    private val installPermissions = listOf(
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
        "android.permission.REQUEST_DELETE_PACKAGES"
    )

    /** [text] without `//`, `/* */` and `<!-- -->` comments. */
    private fun code(text: String): String = text
        .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        // A line holding an address keeps its "//".
        .lines().joinToString("\n") { line -> if (line.contains("://")) line else line.substringBefore("//") }

    /** The manifest's `<uses-permission …/>` elements (comments left out), each as one string. */
    private fun usesPermissions(manifest: String): List<String> =
        Regex("<uses-permission\\b[^>]*>", RegexOption.DOT_MATCHES_ALL).findAll(code(manifest)).map { it.value }.toList()

    @Test
    fun `the manifest asks for no install permission and removes any a library would bring`() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        val elements = usesPermissions(manifest)
        assertTrue("the manifest was read", elements.any { it.contains("android.permission.INTERNET") })
        for (permission in installPermissions) {
            val named = elements.filter { it.contains("\"$permission\"") }
            assertEquals("$permission: one removing element", 1, named.size)
            assertTrue("$permission is removed, not asked for", named.single().contains("tools:node=\"remove\""))
        }
        val text = code(manifest)
        assertFalse("no install-session receiver", text.contains("UpdateInstallReceiver"))
        assertTrue("\"FTATube updated\" still comes", text.contains(".update.PackageReplacedReceiver"))
        assertTrue("\"Download in browser instead\" can see the browser", text.contains("<queries>"))
    }

    @Test
    fun `no source installs packages itself`() {
        val words = listOf(
            "USER_ACTION_NOT_REQUIRED", "setRequireUserAction", "PackageInstaller.SessionParams", "createSession",
            "ACTION_INSTALL_PACKAGE", "canRequestPackageInstalls", "ACTION_MANAGE_UNKNOWN_APP_SOURCES"
        )
        val offenders = main.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .flatMap { f -> code(f.readText()).let { text -> words.filter { text.contains(it) }.map { "${f.relativeTo(main).path}: $it" } } }
            .toList()
        assertEquals(emptyList<String>(), offenders)
        // The check above reads what it should: the updater is there and downloads through DownloadManager.
        val downloads = code(File(main, "java/com/example/update/UpdateDownloads.kt").readText())
        assertTrue(downloads.contains("DownloadManager.Request"))
    }

    @Test
    fun `the filters keep code and drop comments`() {
        assertFalse(code("/** setRequireUserAction(USER_ACTION_NOT_REQUIRED) */ val a = 1").contains("USER_ACTION_NOT_REQUIRED"))
        assertFalse(code("val a = 1 // USER_ACTION_NOT_REQUIRED").contains("USER_ACTION_NOT_REQUIRED"))
        assertFalse(code("<!-- UPDATE_PACKAGES_WITHOUT_USER_ACTION -->").contains("UPDATE_PACKAGES"))
        assertTrue(code("p.setRequireUserAction(X.USER_ACTION_NOT_REQUIRED)").contains("USER_ACTION_NOT_REQUIRED"))
        val asked = usesPermissions("<!-- <uses-permission android:name=\"a.B\" /> -->\n<uses-permission\n  android:name=\"a.C\" />")
        assertEquals(listOf("<uses-permission\n  android:name=\"a.C\" />"), asked)
    }
}
