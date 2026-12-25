package com.example.recap

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/**
 * Sharing the Recap's picture: a PNG in the app's cache (`cache/recap/`, the only folder the
 * app's FileProvider offers, authority `<package>.share`), sent with Android's share sheet
 * (ACTION_SEND, read permission for that one file), or saved to Pictures/StreamShield through
 * MediaStore (Android 10+, no permission, as downloads are saved). A period's cache file is
 * replaced when it is shared again; files older than [KEEP_MS] are removed at the next share or a
 * later start ([cleanUp]).
 */
object RecapShare {
    const val DIR = "recap"
    const val FOLDER = "StreamShield"
    const val CHOOSER_TITLE = "Share your Recap"

    /** Files older than this are removed at start and at the next share (a share target may still be reading a newer one). */
    const val KEEP_MS = 60 * 60_000L

    fun authority(context: Context): String = context.packageName + ".share"

    /** "StreamShield-Recap-2026-11.png". */
    fun fileName(period: RecapPeriod): String = "StreamShield-Recap-${period.key}.png"

    private fun dir(context: Context): File = File(context.cacheDir, DIR)

    /**
     * Writes [bitmap] as the period's PNG in the cache (replacing that period's earlier one) and
     * returns the file. Other periods' pictures are removed once older than [KEEP_MS]: an app
     * shared with a moment ago may still read its file (a mail app attaches it when sending).
     */
    fun writeCacheFile(context: Context, bitmap: Bitmap, period: RecapPeriod, now: Long = System.currentTimeMillis()): File {
        val dir = dir(context).apply { mkdirs() }
        cleanUp(context, now)
        val file = File(dir, fileName(period))
        file.outputStream().use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("PNG not written")
        }
        return file
    }

    /** [file]'s content:// address for other apps. */
    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** Android's share sheet for the picture at [uri]; the receiving app may only read that file. */
    fun shareIntent(uri: Uri): Intent {
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet's preview and the grant to the chosen app go through the clip.
        send.clipData = ClipData.newRawUri("", uri)
        return Intent.createChooser(send, CHOOSER_TITLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Saving to Pictures works without a permission from Android 10 on. */
    val canSaveToPictures: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Saves [bitmap] to Pictures/StreamShield; returns its address. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun saveToPictures(context: Context, bitmap: Bitmap, period: RecapPeriod): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(period))
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create the picture")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Could not write the picture")
            out.use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("PNG not written") }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw if (e is IOException) e else IOException(e.message, e)
        }
        return uri
    }

    /** Removes pictures shared more than [KEEP_MS] ago (at start, off the main thread). */
    fun cleanUp(context: Context, now: Long = System.currentTimeMillis()) {
        dir(context).listFiles()?.forEach { if (now - it.lastModified() > KEEP_MS) it.delete() }
    }
}
