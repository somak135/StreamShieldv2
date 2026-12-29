package com.example.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import java.io.InputStream

/** One download as Android's DownloadManager reports it ([UpdateDownloads.query]). */
data class UpdateDownload(
    val state: State,
    val bytes: Long = 0L,
    /** The whole size when known, else -1. */
    val total: Long = -1L,
    /** DownloadManager.COLUMN_REASON for a failure (or a pause). */
    val reason: Int = 0,
    /** The file's name as written (DownloadManager may have added "-1"); blank when not known. */
    val fileName: String = ""
) {
    enum class State { WAITING, RUNNING, PAUSED, DONE, FAILED }
}

/**
 * Android's DownloadManager as the updater uses it ([SystemUpdateDownloads]; a stand-in in tests).
 * Its calls are binder calls: off the main thread, except [start] and [remove], which are short.
 */
interface UpdateDownloads {
    /**
     * Starts downloading [url] as build [code], where [UpdateInstallRule.destination] says for
     * Android [sdk]; returns its id. Throws when Android's download manager is off or the storage
     * is missing.
     */
    fun start(url: String, code: Int, sdk: Int): Long

    /** Where download [id] is; null when DownloadManager no longer has it (removed, cleared). */
    fun query(id: Long): UpdateDownload?

    /** The finished download's bytes; null when there are none. */
    fun open(id: Long): InputStream?

    /** Stops download [id] and deletes its file (nothing when it is gone). */
    fun remove(id: Long)

    /** The finished download's address to hand to Android's installer (Android 7 only). */
    fun contentUri(id: Long): Uri?
}

/**
 * [UpdateDownloads] through Android's DownloadManager: GitHub's redirects are followed, the
 * download goes on with the app closed, and Android's own notification shows it (on completion
 * too only where its tap installs, [UpdateInstallRule.notifyWhenDone]). No permission is needed
 * for either destination ([UpdateDestination]).
 */
class SystemUpdateDownloads(private val context: Context) : UpdateDownloads {
    private val manager: DownloadManager by lazy {
        context.getSystemService(DownloadManager::class.java) ?: throw UnsupportedOperationException("no DownloadManager")
    }

    override fun start(url: String, code: Int, sdk: Int): Long {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(UpdateInstallRule.title(code))
            .setDescription("Update of FTATube")
            .setMimeType(UpdateInstallRule.APK_MIME)
            .setNotificationVisibility(
                if (UpdateInstallRule.notifyWhenDone(sdk)) DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                else DownloadManager.Request.VISIBILITY_VISIBLE
            )
        when (UpdateInstallRule.destination(sdk)) {
            UpdateDestination.PUBLIC_DOWNLOADS ->
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, UpdateInstallRule.fileName(code))
            UpdateDestination.APP_DOWNLOADS ->
                request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, UpdateInstallRule.fileName(code))
        }
        return manager.enqueue(request)
    }

    override fun query(id: Long): UpdateDownload? {
        manager.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) return null
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val state = when (status) {
                DownloadManager.STATUS_PENDING -> UpdateDownload.State.WAITING
                DownloadManager.STATUS_RUNNING -> UpdateDownload.State.RUNNING
                DownloadManager.STATUS_PAUSED -> UpdateDownload.State.PAUSED
                DownloadManager.STATUS_SUCCESSFUL -> UpdateDownload.State.DONE
                else -> UpdateDownload.State.FAILED
            }
            val local = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
            return UpdateDownload(
                state = state,
                bytes = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                fileName = local?.let { runCatching { Uri.parse(it).lastPathSegment }.getOrNull() }.orEmpty()
            )
        }
        return null
    }

    override fun open(id: Long): InputStream? =
        ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(id))

    override fun remove(id: Long) {
        manager.remove(id)
    }

    override fun contentUri(id: Long): Uri? = manager.getUriForDownloadedFile(id)
}
