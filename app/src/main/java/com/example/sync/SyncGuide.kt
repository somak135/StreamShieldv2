package com.example.sync

import com.example.update.UpdateRule

/**
 * The plain-language sync guide on GitHub (docs/SYNC.md) and its sections, opened by Settings →
 * Sync's "Learn more" links. The anchors are GitHub's for the guide's headings: keep them in step
 * when a heading changes (SyncGuideTest reads the guide).
 */
object SyncGuide {
    const val URL = "${UpdateRule.REPO}/blob/main/docs/SYNC.md"
    const val SET_UP = "$URL#set-up-sync-on-your-first-phone"
    const val ADD_PHONE = "$URL#add-another-phone"
    const val ADD_COMPUTER = "$URL#add-your-computer"
    const val POST_BOX = "$URL#about-the-post-box"
}
