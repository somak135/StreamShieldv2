package com.example.imports

import com.example.sync.SyncBudget

/** What Settings says about an import (the summary before it, the banner after it). */
object ImportTexts {

    /** The banner when the app's own backup was picked together with other files. */
    const val BACKUP_ON_ITS_OWN = "Choose the FTATube backup on its own"

    /** "Import from Google Takeout?" */
    fun title(summary: ImportSummary): String {
        val names = summary.sources.map { it.label }.distinct()
        return when (names.size) {
            0 -> "Import these files?"
            1 -> "Import from ${names[0]}?"
            else -> "Import from ${names.dropLast(1).joinToString(", ")} and ${names.last()}?"
        }
    }

    /**
     * The summary: what was found, what will be left out and how it meets the library.
     * [localHistory] (sync on): watched videos older than 90 days, which stay on this phone
     * ([com.example.data.WatchEntryEntity.localOnly]); [leftOutForSync] watched videos of the
     * last 90 days and [searchesLeftOut] searches stay out because even what syncs would be too
     * much; [recordsWithoutSync] (sync off) is how many items that sync the library holds
     * afterwards, said when that is more than sync could carry if it were turned on later.
     */
    fun body(
        summary: ImportSummary,
        leftOutForSync: Int,
        searchesLeftOut: Int = 0,
        recordsWithoutSync: Int = 0,
        localHistory: Int = 0
    ): String = buildString {
        val found = listOfNotNull(
            plural(summary.subscriptions + summary.channelsToLookUp, "subscription", "subscriptions"),
            plural(summary.watched, "watched video", "watched videos"),
            plural(summary.playlists, "playlist", "playlists")?.let { p ->
                if (summary.playlistVideos > 0) "$p (${plural(summary.playlistVideos, "video", "videos")})" else p
            },
            plural(summary.searches, "search", "searches")
        )
        append("Found: ").append(found.joinToString(", ")).append('.')
        if (summary.channelsToLookUp > 0) {
            val n = summary.channelsToLookUp
            append("\n\n")
            append(
                if (n == 1) "1 subscription is saved by the channel's name: FTATube looks it up on YouTube while importing, " +
                    "and leaves it out if YouTube cannot find it."
                else "${formatCount(n)} subscriptions are saved by the channel's name: FTATube looks them up on YouTube " +
                    "while importing, and leaves out any YouTube cannot find."
            )
        }
        if (summary.undated > 0) {
            append("\n\n")
            append(
                if (summary.undated == summary.watched) "The file has no viewing times, so these videos go to the bottom of History."
                else "${plural(summary.undated, "watched video has", "watched videos have")} no viewing time; they go to the bottom of History."
            )
        }
        if (localHistory > 0) {
            append("\n\n")
            append(localHistoryText(localHistory))
        }
        if (leftOutForSync > 0 || searchesLeftOut > 0) {
            val out = listOfNotNull(
                if (leftOutForSync == 1) "the oldest watched video from the last 90 days"
                else if (leftOutForSync > 1) "the ${formatCount(leftOutForSync)} oldest watched videos from the last 90 days" else null,
                if (searchesLeftOut == 1) "the oldest search" else if (searchesLeftOut > 1) "the ${formatCount(searchesLeftOut)} oldest searches" else null
            )
            append("\n\n")
            append("Library sync is on and can carry about ${formatCount(SyncBudget.RECORDS)} items, so ")
            append(out.joinToString(" and ")).append(if (leftOutForSync + searchesLeftOut == 1) " stays out." else " stay out.")
        }
        if (recordsWithoutSync > SyncBudget.RECORDS) {
            append("\n\n")
            append("Library sync can carry about ${formatCount(SyncBudget.RECORDS)} items. After this import the library has about ")
            append(formatCount(recordsWithoutSync)).append(" items that would sync, too many to turn sync on later.")
        }
        val skipped = summary.skipped.filterValues { it > 0 }
        if (skipped.isNotEmpty()) {
            append("\n\n")
            append("Not imported: ").append(skipped.entries.joinToString(", ") { it.key.count(it.value) }).append('.')
        }
        append("\n\n")
        append("Nothing on this phone is removed or replaced; the import only adds. Importing the same file again changes nothing.")
    }

    /** The banner when an import finished. */
    fun done(r: ImportResult): String {
        val parts = listOfNotNull(
            plural(r.subscriptionsAdded, "subscription", "subscriptions"),
            plural(r.historyAdded, "watched video", "watched videos"),
            plural(r.playlistsCreated, "playlist", "playlists"),
            plural(r.playlistVideosAdded, "video in playlists", "videos in playlists"),
            plural(r.searchesAdded, "search", "searches")
        )
        val channelsLeftOut = r.channelsNotFound + r.channelsNotLookedUp + r.channelsOverLimit
        val main = if (parts.isEmpty()) {
            when {
                r.historyUpdated > 0 -> "Import finished: ${plural(r.historyUpdated, "watched video", "watched videos")} brought up to date"
                // Not "everything was already here": channels of the file were left out.
                channelsLeftOut > 0 -> "Import finished: nothing new added"
                else -> "Import finished: everything was already here"
            }
        } else {
            "Imported " + parts.joinToString(", ")
        }
        val notes = listOfNotNull(
            plural(r.historyLeftOut, "video", "videos")?.let { "$it from the last 90 days left out for sync" },
            plural(r.channelsNotFound, "channel not found on YouTube", "channels not found on YouTube"),
            // Another import of the same file asks for these again (it changes nothing else).
            plural(r.channelsNotLookedUp, "channel could not be looked up", "channels could not be looked up")
                ?.let { "$it: import the file again on a connection" },
            plural(r.channelsOverLimit, "channel", "channels")?.let { "$it past the ${ChannelLookup.MAX} looked up per import" }
        )
        val withNotes = if (notes.isEmpty()) main else "$main (${notes.joinToString("; ")})"
        return if (r.historyLocal > 0) "$withNotes. ${localHistoryText(r.historyLocal)}" else withNotes
    }

    /**
     * With sync on, what happens to imported history older than 90 days (local history, SPEC 4):
     * "History older than 90 days stays on this phone (36,000 videos): other devices get the last 90 days."
     */
    fun localHistoryText(videos: Int): String =
        "History older than 90 days stays on this phone (${formatCount(videos)} ${if (videos == 1) "video" else "videos"}): " +
            "other devices get the last 90 days."

    /**
     * What a StreamShield backup file holds, in the "Import backup?" dialog:
     * "1 subscription, 2 playlists (5 videos), 12 watched videos, 1 search, and settings."
     */
    fun backupContents(s: com.example.data.BackupSummary): String {
        val playlists = countOf(s.playlists, "playlist", "playlists") +
            if (s.playlists > 0) " (${countOf(s.playlistItems, "video", "videos")})" else ""
        return listOf(
            countOf(s.subscriptions, "subscription", "subscriptions"),
            playlists,
            countOf(s.history, "watched video", "watched videos"),
            countOf(s.searches, "search", "searches")
        ).joinToString(", ") + ", and settings."
    }

    /** The banner after Export: "Backup saved: 12 watched videos, 2 playlists, 1 subscription". */
    fun backupSaved(s: com.example.data.BackupSummary): String = "Backup saved: " + backupCounts(s)

    /** The banner after a backup was merged or restored. */
    fun backupImported(s: com.example.data.BackupSummary, merged: Boolean): String =
        (if (merged) "Backup merged: " else "Backup restored: ") + backupCounts(s)

    private fun backupCounts(s: com.example.data.BackupSummary): String = listOf(
        countOf(s.history, "watched video", "watched videos"),
        countOf(s.playlists, "playlist", "playlists"),
        countOf(s.subscriptions, "subscription", "subscriptions")
    ).joinToString(", ")

    /** "0 playlists", "1 search", "903 searches" (zero included). */
    private fun countOf(n: Int, one: String, many: String): String = "${formatCount(n)} ${if (n == 1) one else many}"

    /** "1 search", "903 searches"; null for 0. */
    private fun plural(n: Int, one: String, many: String): String? =
        if (n <= 0) null else "${formatCount(n)} ${if (n == 1) one else many}"

    /** While an import runs (under the Import row). */
    fun progress(done: Int, total: Int): String =
        if (total <= 0) "Importing… reading the files" else "Importing… ${formatCount(done)} of ${formatCount(total)}"
}
