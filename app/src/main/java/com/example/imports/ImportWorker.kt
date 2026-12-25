package com.example.imports

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import com.example.sync.SyncEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Reading picked files ([ImportScanner]); used for the summary and again by [ImportWorker]. */
object ImportFiles {
    /** Reads every one of [uris] into [sink]. Runs on the calling thread (call it off the main one). */
    fun collect(context: Context, uris: List<Uri>, sink: ImportSink) {
        val scanner = ImportScanner(File(context.cacheDir, "import"))
        for (uri in uris) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                if (input == null) {
                    sink.add(ImportItem.Skip(SkipReason.UNREADABLE))
                    continue
                }
                input.use { scanner.read(it, displayName(context, uri), sink) }
            } catch (e: Exception) {
                sink.add(ImportItem.Skip(SkipReason.UNREADABLE))
            }
        }
    }

    /** The picked file's name ("takeout-20261224T101010Z-001.zip"), or "". */
    fun displayName(context: Context, uri: Uri): String = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0).orEmpty() else ""
        } ?: uri.lastPathSegment.orEmpty()
    } catch (_: Exception) {
        uri.lastPathSegment.orEmpty()
    }
}

/**
 * Runs an import the user confirmed (Settings → Backup & restore → Import): reads the picked
 * files again (nothing large is kept between the summary and the import) and writes them in
 * batches ([ImportWriter]). A worker, so a big import goes on with the screen off. Progress is
 * reported at most every [PROGRESS_EVERY_MS]; the result (counts) is the output data.
 */
class ImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val uris = inputData.getStringArray(KEY_URIS)?.map(Uri::parse).orEmpty()
        val engine = SyncEngine.getInstance(ctx)
        val db = StreamShieldDatabase.getInstance(ctx)
        val library = LibraryRepository(db.libraryDao(), engine.recorder)
        // The picked files' read permission is given back only when the import is over: a
        // stopped worker (the time limit, the system) runs again and reads them again.
        var over = false
        return try {
            withContext(Dispatchers.IO) {
                // The other devices' latest first: the import is merged with it, and its changes
                // are new versions that would win over anything not yet pulled (SPEC 3).
                if (engine.isOn) try { engine.syncNow() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
                val collector = ImportCollector()
                ImportFiles.collect(ctx, uris, collector)
                if (collector.summary().isEmpty && (collector.skipped[SkipReason.UNREADABLE] ?: 0) > 0) {
                    // The summary had found something: the files are gone, or no longer allowed.
                    over = true
                    return@withContext Result.failure(workDataOf(KEY_ERROR to COULD_NOT_READ_AGAIN))
                }
                // Channels saved by name (NewPipe's /user/ and /@ addresses): YouTube's own lookup,
                // before the plan, so the sync budget counts the ones that resolve.
                val leftOut = ChannelLookup.resolveInto(collector, InnerTubeChannelResolver()) { isStopped }
                collector.finish { ids ->
                    ids.chunked(ImportWriter.BATCH).flatMap { db.libraryDao().videosFor(it) }.associate { it.videoId to it.title }
                }
                val writer = ImportWriter(db, library)
                val plan = writer.planHistory(collector, engine.isOn)
                var lastReport = 0L
                val result = writer.write(
                    collector, plan,
                    onProgress = { done, total ->
                        val t = SystemClock.elapsedRealtime()
                        if (lastReport == 0L || t - lastReport >= PROGRESS_EVERY_MS) {
                            lastReport = t
                            setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                        }
                    },
                    isStopped = { isStopped }
                )
                // Videos the files did not name (Takeout's playlists hold only ids): on Wi-Fi only.
                if (!isStopped && onWifi(ctx)) {
                    val blank = plan.kept.filter { it.title.isBlank() }.map { it.videoId } +
                        collector.playlists.values.flatMap { p -> p.items.values.filter { it.title.isBlank() }.map { it.videoId } }
                    if (blank.isNotEmpty()) TitleBackfill().fill(db, library, blank) { isStopped }
                }
                over = !isStopped
                Result.success(
                    result.copy(
                        channelsNotFound = leftOut.notFound, channelsNotLookedUp = leftOut.notLookedUp, channelsOverLimit = leftOut.overLimit
                    ).toData()
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            over = true
            Result.failure(workDataOf(KEY_ERROR to (e.message ?: e.javaClass.simpleName).take(200)))
        } finally {
            if (over) for (uri in uris) {
                try {
                    ctx.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
            }
        }
    }

    companion object {
        const val NAME = "library_import"
        const val KEY_URIS = "uris"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        /** The banner's words when the files could not be read for the import itself. */
        const val COULD_NOT_READ_AGAIN = "could not read the file again (moved, deleted or no longer allowed)"
        /** The app's rule for progress writes. */
        const val PROGRESS_EVERY_MS = 15_000L

        /**
         * Starts importing [uris] and returns the work's id. One import at a time: while one runs,
         * another is not started (callers check first). The picked files' read permission is kept until it ends.
         */
        fun start(context: Context, uris: List<Uri>): UUID {
            for (uri in uris) {
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                    // Not every provider grants it; the permission given with the pick lasts while the app runs.
                }
            }
            val request = OneTimeWorkRequestBuilder<ImportWorker>()
                .setInputData(Data.Builder().putStringArray(KEY_URIS, uris.map { it.toString() }.toTypedArray()).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
            return request.id
        }

        /** An unmetered network (Wi-Fi) is up. */
        private fun onWifi(context: Context): Boolean = try {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            cm?.activeNetwork != null && !cm.isActiveNetworkMetered
        } catch (_: Exception) {
            false
        }

        fun ImportResult.toData(): Data = workDataOf(
            "subs" to subscriptionsAdded, "added" to historyAdded, "updated" to historyUpdated, "leftOut" to historyLeftOut,
            "playlists" to playlistsCreated, "items" to playlistVideosAdded, "searches" to searchesAdded, "local" to historyLocal,
            "notFound" to channelsNotFound, "notLookedUp" to channelsNotLookedUp, "overLimit" to channelsOverLimit
        )

        fun resultOf(data: Data): ImportResult = ImportResult(
            subscriptionsAdded = data.getInt("subs", 0),
            historyAdded = data.getInt("added", 0),
            historyUpdated = data.getInt("updated", 0),
            historyLeftOut = data.getInt("leftOut", 0),
            playlistsCreated = data.getInt("playlists", 0),
            playlistVideosAdded = data.getInt("items", 0),
            searchesAdded = data.getInt("searches", 0),
            historyLocal = data.getInt("local", 0),
            channelsNotFound = data.getInt("notFound", 0),
            channelsNotLookedUp = data.getInt("notLookedUp", 0),
            channelsOverLimit = data.getInt("overLimit", 0)
        )
    }
}
