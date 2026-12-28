package com.example.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The in-app update always lets Android ask (28 Dec 2026): Google Play Protect blocked every new
 * build that held REQUEST_INSTALL_PACKAGES together with the silent install
 * (`setRequireUserAction(USER_ACTION_NOT_REQUIRED)`, UPDATE_PACKAGES_WITHOUT_USER_ACTION) as a
 * "Harmful app", and scanned the same app without the silent call as safe. Read from the source
 * tree, comments left out; the "Build APK" workflow checks the built APK as well.
 */
class UpdateNoSilentInstallTest {
    private val main = File(".").absoluteFile.let { File(it, "src/main").canonicalFile }

    /** [text] without `//`, `/* */` and `<!-- -->` comments. */
    private fun code(text: String): String = text
        .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        // A line holding an address keeps its "//".
        .lines().joinToString("\n") { line -> if (line.contains("://")) line else line.substringBefore("//") }

    @Test
    fun `the manifest asks for the install permission but never for updates without the user`() {
        val manifest = code(File(main, "AndroidManifest.xml").readText())
        assertTrue(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
        assertFalse(manifest.contains("UPDATE_PACKAGES_WITHOUT_USER_ACTION"))
        assertFalse(manifest.contains("REQUEST_DELETE_PACKAGES"))
        assertTrue("Android's answer reaches the app", manifest.contains(".update.UpdateInstallReceiver"))
        assertTrue("\"Download in browser instead\" can see the browser", manifest.contains("<queries>"))
    }

    @Test
    fun `no source asks Android to skip the confirmation`() {
        val offenders = main.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "xml") }
            .filter { f -> code(f.readText()).let { it.contains("USER_ACTION_NOT_REQUIRED") || it.contains("setRequireUserAction") } }
            .map { it.relativeTo(main).path }
            .toList()
        assertEquals(emptyList<String>(), offenders)
        // The check above reads what it should: the updater is there and installs through a session.
        val updater = code(File(main, "java/com/example/update/AppUpdater.kt").readText())
        assertTrue(updater.contains("PackageInstaller.SessionParams"))
    }

    @Test
    fun `the comment filter keeps code and drops comments`() {
        assertFalse(code("/** setRequireUserAction(USER_ACTION_NOT_REQUIRED) */ val a = 1").contains("USER_ACTION_NOT_REQUIRED"))
        assertFalse(code("val a = 1 // USER_ACTION_NOT_REQUIRED").contains("USER_ACTION_NOT_REQUIRED"))
        assertFalse(code("<!-- UPDATE_PACKAGES_WITHOUT_USER_ACTION -->").contains("UPDATE_PACKAGES"))
        assertTrue(code("p.setRequireUserAction(X.USER_ACTION_NOT_REQUIRED)").contains("USER_ACTION_NOT_REQUIRED"))
        assertTrue(code("<uses-permission android:name=\"android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION\" />").contains("UPDATE_PACKAGES"))
    }
}
