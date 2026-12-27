package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.sync.SyncGuide
import com.example.update.UpdateRule

/**
 * The step-by-step guides on GitHub for the Settings pages a first-time user may not find their
 * way through (the owner's request, December 2026): Sync, Ask and Backup & restore each have a
 * "Step-by-step guide" row at the top that opens the whole guide (no anchor) in the phone's
 * browser. The files are in the repository's docs folder ([FILES]; GuidesTest checks they exist).
 */
object Guides {
    const val SYNC = SyncGuide.URL
    const val ASK = "${UpdateRule.REPO}/blob/main/docs/ASK.md"
    const val BACKUP = "${UpdateRule.REPO}/blob/main/docs/BACKUP.md"

    /** Each guide's address with the file it names in docs/. */
    val FILES: Map<String, String> = mapOf(SYNC to "SYNC.md", ASK to "ASK.md", BACKUP to "BACKUP.md")

    /**
     * Opens [url] in the phone's browser, never a WebView (Cloudflare's sign-in does not work in
     * one, and GitHub's pages are better read there). False when no app could open it.
     */
    fun openInBrowser(context: Context, url: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    }.isSuccess
}
