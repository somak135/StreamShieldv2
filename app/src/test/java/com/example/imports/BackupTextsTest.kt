package com.example.imports

import com.example.data.BackupSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the backup dialog and the banners after Export / Merge say, one and many. */
class BackupTextsTest {

    private fun summary(subs: Int, playlists: Int, items: Int, history: Int, searches: Int) =
        BackupSummary(exportedAt = 1L, device = "Phone", subscriptions = subs, playlists = playlists, playlistItems = items,
            history = history, searches = searches, bookmarks = 0)

    @Test
    fun `the backup dialog says 1 search, not 1 searches`() {
        assertEquals(
            "1 subscription, 1 playlist (1 video), 1 watched video, 1 search, and settings.",
            ImportTexts.backupContents(summary(1, 1, 1, 1, 1))
        )
        assertEquals(
            "3 subscriptions, 2 playlists (5 videos), 12 watched videos, 903 searches, and settings.",
            ImportTexts.backupContents(summary(3, 2, 5, 12, 903))
        )
        assertEquals(
            "0 subscriptions, 0 playlists, 0 watched videos, 0 searches, and settings.",
            ImportTexts.backupContents(summary(0, 0, 0, 0, 0))
        )
    }

    @Test
    fun `Export and Merge say what they did`() {
        assertEquals("Backup saved: 12 watched videos, 1 playlist, 3 subscriptions", ImportTexts.backupSaved(summary(3, 1, 4, 12, 0)))
        assertEquals("Backup merged: 1 watched video, 2 playlists, 1 subscription", ImportTexts.backupImported(summary(1, 2, 0, 1, 0), merged = true))
        assertEquals("Backup restored: 1 watched video, 2 playlists, 1 subscription", ImportTexts.backupImported(summary(1, 2, 0, 1, 0), merged = false))
    }

    @Test
    fun `the backup-on-its-own banner names the app FTATube`() {
        assertEquals("Choose the FTATube backup on its own", ImportTexts.BACKUP_ON_ITS_OWN)
    }
}
