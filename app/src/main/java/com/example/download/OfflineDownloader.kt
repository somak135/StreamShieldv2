package com.example.download

import android.content.Context
import com.example.data.OfflineDao
import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.offline.DownloadLoudness
import com.example.offline.SongLoudness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.IOException

/**
 * How one download attempt ended. [REPLACED]: a smart download asked for by hand while it was
 * fetched; the regular download that took its row fetches its own file (OfflineDownloader.markSaved).
 */
enum class DownloadOutcome { DONE, RETRY, FAILED, SKIPPED, REPLACED }

/**
 * Downloads one offline item: finds its streams, fetches them, merges / remuxes them and saves
 * the result (public folder for manual downloads, inside the app for smart downloads).
 * Blocking; run on an IO thread.
 */
class OfflineDownloader(
    private val context: Context,
    private val dao: OfflineDao,
    /** Smart downloads only keep songs of this length (seconds); manual downloads take anything. */
    private val songLengthRange: IntRange? = null
) {
    private class Progress {
        @Volatile var done: Long = 0L
        @Volatile var total: Long = 0L
    }

    suspend fun run(
        itemId: String,
        isStopped: () -> Boolean,
        onProgress: suspend (title: String, fraction: Float) -> Unit
    ): DownloadOutcome {
        val item = dao.getItem(itemId) ?: return DownloadOutcome.FAILED
        if (item.isDone && OfflineStorage.exists(context, item.location)) return DownloadOutcome.DONE
        // Its own writes go only to a row still of the kind it is fetched as (OfflineDao.updateProgress).
        dao.updateStatusOf(itemId, item.origin, OfflineStatus.DOWNLOADING.name, "")
        val tempBase = tempBaseFor(context, item)
        // A song learns its loudness from NewPipe's own player answer (no extra request), for
        // volume levelling (DownloadLoudness); other downloads read nothing from it.
        val levelled = DownloadLoudness.levels(item)
        var reading: SongLoudness.Reading? = null
        fun lookUp(): StreamInfo {
            if (!levelled) return NewPipeSupport.streamInfo(item.videoId)
            SongLoudness.Capture.watch(item.videoId)
            try {
                return NewPipeSupport.streamInfo(item.videoId)
            } finally {
                SongLoudness.Capture.take(item.videoId)?.let { reading = it }
            }
        }
        try {
            var info = lookUp()
            val duration = info.duration
            if (songLengthRange != null && duration > 0 && duration.toInt() !in songLengthRange) {
                dao.deleteItemOf(itemId, item.origin)
                return DownloadOutcome.SKIPPED
            }
            var plan = choosePlan(info, item) ?: throw IOException("No downloadable stream for this video")
            // The title shown while it downloads; the names it is saved under are read when it is saved.
            val title = keptNames(item, info.name, info.uploaderName).first
            // The file is named after YouTube's title, as always.
            val fileTitle = info.name.orEmpty().ifBlank { item.title }

            var parts = Parts(null, null)
            val progress = Progress()
            var lastReport = 0L
            val estimated = plan.estimatedBytes(duration)
            suspend fun report(force: Boolean = false) {
                val now = System.currentTimeMillis()
                if (!force && now - lastReport < PROGRESS_REPORT_MS) return
                lastReport = now
                val total = if (progress.total > 0) progress.total else estimated
                dao.updateProgress(itemId, item.origin, OfflineStatus.DOWNLOADING.name, progress.done, total)
                onProgress(title, if (total > 0) (progress.done.toFloat() / total).coerceIn(0f, 1f) else 0f)
            }

            // Fetch (re-resolving if a stream link expired on the way), reporting progress meanwhile.
            coroutineScope {
                val reporter = launch {
                    while (true) {
                        delay(PROGRESS_REPORT_MS)
                        report(force = true)
                    }
                }
                try {
                    var attempt = 0
                    while (true) {
                        try {
                            parts = fetchAll(plan, tempBase, progress, isStopped)
                            break
                        } catch (e: ExpiredUrlException) {
                            attempt++
                            if (attempt > 2) throw e
                            info = lookUp()
                            plan = choosePlan(info, item) ?: throw IOException("No downloadable stream for this video")
                        }
                    }
                } finally {
                    reporter.cancel()
                }
            }
            report(force = true)

            // Merge / remux into the final file.
            val output = File(tempBase.path + "-out")
            var container = plan.container
            var label = plan.label
            val videoFile = parts.video
            val audioFile = parts.audio
            val result: File = when {
                videoFile != null && audioFile != null -> try {
                    MediaRemuxer.remux(listOf(videoFile, audioFile), output, plan.container)
                    output
                } catch (e: IOException) {
                    // Could not merge on this phone: fall back to a stream with sound built in.
                    val fallback = StreamChoice.progressivePlan(NewPipeSupport.videoCandidates(info), item.targetHeight)
                        ?: throw e
                    val single = fetchAll(fallback, tempBase, Progress(), isStopped).video ?: throw e
                    container = fallback.container
                    label = fallback.label
                    single
                }
                audioFile != null && plan.container == Container.MP4 -> try {
                    // YouTube's audio is a fragmented MP4; a plain .m4a works in every player.
                    MediaRemuxer.remux(listOf(audioFile), output, Container.MP4)
                    output
                } catch (_: IOException) {
                    audioFile
                }
                // A song saved to the Music folder in Opus: an Ogg Opus file (.opus), which music
                // players and file managers know better than an audio-only .webm (Android 10+;
                // the same Opus packets, not re-encoded). Kept as .webm if that fails, or if the
                // written file does not read back as the same Opus audio (checkOggOpus).
                audioFile != null && plan.container == Container.WEBM && wantsOgg(item) -> try {
                    MediaRemuxer.remux(listOf(audioFile), output, Container.OGG)
                    MediaRemuxer.checkOggOpus(output, audioFile)
                    container = Container.OGG
                    output
                } catch (_: IOException) {
                    audioFile
                }
                audioFile != null -> audioFile
                videoFile != null -> videoFile
                else -> throw IOException("Nothing was downloaded")
            }
            if (isStopped()) throw CancellationException("Download stopped")

            val audioOnly = item.audioOnly
            val location = if (item.origin == OfflineOrigin.SMART.name) {
                OfflineStorage.saveSmart(context, result, item.videoId, container)
            } else {
                OfflineStorage.savePublic(context, result, fileTitle, container, audioOnly)
            }
            // Deleted while it was being fetched, or asked for by hand while it was a smart download
            // (now a regular download, which fetches its own file): do not leave a file nothing
            // refers to, nor overwrite the regular download.
            val row = dao.getItem(itemId)
            if (row == null || row.origin != item.origin) return dropSaved(location, tempBase, deleted = row == null)
            OfflineStorage.saveThumbnail(context, item.videoId)
            val seconds = if (duration > 0) duration.toInt() else item.durationSec
            val (savedTitle, savedChannel) = markSaved(
                dao, item, info.name, info.uploaderName, location, OfflineStorage.mimeType(container, audioOnly), label,
                result.length(), seconds, System.currentTimeMillis()
            ) ?: return dropSaved(location, tempBase, deleted = dao.getItem(itemId) == null)
            onProgress(savedTitle, 1f)
            cleanTemp(tempBase)
            if (levelled) keepLoudness(item, reading, SongLoudness.itagOf(plan.audio?.url))
            // A song's lyrics are kept with it, for playing without a connection ("Synced lyrics" on).
            if (item.isMusic) {
                keepLyrics(com.example.lyrics.LyricsSong(item.videoId, savedTitle, savedChannel, seconds))
            }
            return DownloadOutcome.DONE
        } catch (e: CancellationException) {
            // Stopped (user deleted it, or the conditions for the work are gone): resume later.
            withContext(NonCancellable) {
                dao.updateStatusOf(itemId, item.origin, OfflineStatus.QUEUED.name, "")
            }
            throw e
        } catch (e: IOException) {
            dao.updateStatusOf(itemId, item.origin, OfflineStatus.FAILED.name, DownloadErrors.describe(e))
            return DownloadOutcome.RETRY
        } catch (e: Exception) {
            // Extraction errors (age-restricted, unavailable, YouTube changes): not worth retrying.
            dao.updateStatusOf(itemId, item.origin, OfflineStatus.FAILED.name, DownloadErrors.describe(e))
            cleanTemp(tempBase)
            return DownloadOutcome.FAILED
        }
    }

    /**
     * One lyrics lookup for a downloaded song (none with "Synced lyrics" off). Never fails the
     * download, which is saved already: a stop meanwhile (cancellation included) only skips the
     * lyrics, which the sheet looks up when it opens. Deleted during the lookup (a smart
     * download's worker is not stopped by a delete), nothing is kept.
     */
    private suspend fun keepLyrics(song: com.example.lyrics.LyricsSong) {
        try {
            val prefs = com.example.data.UserPreferencesRepository(context).preferencesFlow.first()
            if (prefs.syncedLyrics) {
                com.example.lyrics.LyricsService.get(context).forDownload(song) {
                    dao.allItems().any { it.videoId == song.videoId }
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Keeps a downloaded song's loudness for volume levelling (DownloadLoudness): from NewPipe's
     * answer ([reading]) for the saved format [itag], else one request of our own, only while
     * "Volume levelling" is on (the backfill asks later if it is turned on). Never fails the
     * download, which is saved already; a stop meanwhile only skips it (the backfill asks later).
     * Logcat: the video id and the value, never a title.
     */
    private suspend fun keepLoudness(item: OfflineItemEntity, reading: SongLoudness.Reading?, itag: Int?) {
        try {
            val store = DownloadLoudness(context)
            var lkfs = reading?.absoluteLkfs(itag)
            var from = "NewPipe's answer"
            if (lkfs == null) {
                val prefs = com.example.data.UserPreferencesRepository(context).preferencesFlow.first()
                if (!prefs.volumeLevelling) return
                lkfs = SongLoudness.fetchOwn(NewPipeSupport.http, item.videoId)?.absoluteLkfs(itag)
                from = "own request"
            }
            if (lkfs == null) {
                store.missed(item.id, System.currentTimeMillis())
            } else {
                store.keep(item.id, lkfs)
            }
            try {
                val text = if (lkfs == null) "unknown ($from) -> volume 1" else {
                    val db = lkfs - SongLoudness.MUSIC_TARGET_LKFS
                    "%.2f dB (%s) -> volume %.3f".format(java.util.Locale.ROOT, db, from, SongLoudness.volumeFor(db))
                }
                android.util.Log.i("StreamShield", "Volume: download ${item.videoId} loudness $text")
            } catch (_: Throwable) {
            }
        } catch (_: Exception) {
            // Cancellation included: the download is saved, and must not go back to the queue.
        }
    }

    private fun choosePlan(info: StreamInfo, item: OfflineItemEntity): DownloadPlan? {
        val audios = NewPipeSupport.audioCandidates(info)
        return if (item.audioOnly) {
            StreamChoice.audioPlan(audios, audioChoiceOf(item))
        } else {
            StreamChoice.videoPlan(NewPipeSupport.videoCandidates(info), audios, item.targetHeight)
        }
    }

    private class Parts(val video: File?, val audio: File?)

    /**
     * Downloads the plan's streams into temp files named after the stream (itag and size), so a
     * resumed download only continues a file of the same stream; leftovers of other streams
     * (another quality, an expired link resolved to a different stream) are removed.
     */
    private fun fetchAll(plan: DownloadPlan, tempBase: File, progress: Progress, isStopped: () -> Boolean): Parts {
        val videoFile = plan.video?.let { partFile(tempBase, "v", it.url) }
        val audioFile = plan.audio?.let { partFile(tempBase, "a", it.url) }
        val keep = setOfNotNull(videoFile?.name, audioFile?.name)
        tempBase.parentFile?.listFiles()?.forEach { f ->
            val isPart = f.name.startsWith(tempBase.name + "-v-") || f.name.startsWith(tempBase.name + "-a-")
            if (isPart && f.name !in keep) f.delete()
        }
        val parts = listOfNotNull(plan.video?.let { it.url to videoFile!! }, plan.audio?.let { it.url to audioFile!! })
        val totals = LongArray(parts.size) { -1L }
        val done = LongArray(parts.size)
        parts.forEachIndexed { i, (url, file) ->
            totals[i] = RangeFetcher.contentLengthFromUrl(url)
            done[i] = if (file.exists()) file.length() else 0L
        }
        parts.forEachIndexed { i, (url, file) ->
            RangeFetcher.fetch(url, file, isStopped) { d, t ->
                done[i] = d
                if (t > 0) totals[i] = t
                progress.done = done.sum()
                progress.total = if (totals.all { it > 0 }) totals.sum() else 0L
            }
        }
        return Parts(videoFile, audioFile)
    }

    private fun cleanTemp(tempBase: File) = deleteTemp(tempBase)

    /**
     * A file saved for a row that is gone ([deleted]: stopped, as before) or that became another
     * kind of download while it was fetched ([DownloadOutcome.REPLACED]) is deleted.
     */
    private fun dropSaved(location: String, tempBase: File, deleted: Boolean): DownloadOutcome {
        OfflineStorage.delete(context, location)
        cleanTemp(tempBase)
        if (deleted) throw CancellationException("Download deleted")
        return DownloadOutcome.REPLACED
    }

    companion object {
        /**
         * Progress is written to the library this often (each write refreshes the downloads
         * list and redraws what shows it; 750 ms before, the notification moves by whole percents).
         */
        private const val PROGRESS_REPORT_MS = 2_000L

        /**
         * The title and channel a finished download is listed and played under: YouTube's
         * ([youTubeTitle], [youTubeChannel], from NewPipe), except for a download made by hand in
         * the Music tab ([OfflineItemEntity.fromMusicTab]), which keeps the title and artist
         * YouTube Music showed there (its page in the player, Quick picks): a music video's YouTube
         * title is "Artist - Song (Official Video)" by the uploader. Smart downloads take YouTube's:
         * their names come from the library or YouTube's lists, which are no better. Blank names
         * are filled from the other side.
         */
        internal fun keptNames(item: OfflineItemEntity, youTubeTitle: String?, youTubeChannel: String?): Pair<String, String> {
            val keep = item.fromMusicTab && item.origin == OfflineOrigin.MANUAL.name
            val title = if (keep && item.title.isNotBlank()) item.title else youTubeTitle.orEmpty().ifBlank { item.title }
            val channel = if (keep && item.channelName.isNotBlank()) item.channelName else youTubeChannel.orEmpty().ifBlank { item.channelName }
            return title to channel
        }

        /**
         * Marks [item]'s download (fetched as [item] was then) done, saved at [location], under
         * the [keptNames] of the row as it is now: a download asked for again in the Music tab
         * while it was fetched keeps YouTube Music's names, not YouTube's. Only while the row is
         * still of the kind it was fetched as ([OfflineDao.markDone]): returns the names saved, or
         * null when the row is gone or became another kind of download (a smart download asked for
         * by hand), whose row this leaves alone; the file is then the caller's to delete.
         */
        internal suspend fun markSaved(
            dao: OfflineDao,
            item: OfflineItemEntity,
            youTubeTitle: String?,
            youTubeChannel: String?,
            location: String,
            mimeType: String,
            qualityLabel: String,
            size: Long,
            durationSec: Int,
            completedAt: Long
        ): Pair<String, String>? {
            val row = dao.getItem(item.id)?.takeIf { it.origin == item.origin } ?: return null
            val (title, channel) = keptNames(row, youTubeTitle, youTubeChannel)
            val changed = dao.markDone(
                id = item.id,
                origin = item.origin,
                location = location,
                mimeType = mimeType,
                qualityLabel = qualityLabel,
                size = size,
                completedAt = completedAt,
                title = title,
                channelName = channel,
                durationSec = durationSec
            )
            return if (changed > 0) title to channel else null
        }

        /**
         * Which audio a song download keeps: smart downloads YouTube's best (Opus, like the songs
         * "Keep next songs ready" saves); a download made by hand what its sheet chose, stored in
         * the row's targetHeight ([AudioChoice.fromStored]; every row made before the choice
         * existed is AAC, as it was).
         */
        internal fun audioChoiceOf(item: OfflineItemEntity): AudioChoice =
            if (item.origin == OfflineOrigin.SMART.name) AudioChoice.OPUS else AudioChoice.fromStored(item.targetHeight)

        /** An Opus song saved to the Music folder becomes an Ogg Opus file where Android can write one. */
        private fun wantsOgg(item: OfflineItemEntity): Boolean =
            item.audioOnly && item.origin != OfflineOrigin.SMART.name && MediaRemuxer.canWriteOgg

        /** Manual and smart downloads of the same song use separate temp files. */
        private fun tempBaseFor(context: Context, item: OfflineItemEntity): File {
            val prefix = if (item.origin == OfflineOrigin.SMART.name) "s_" else "m_"
            return File(OfflineStorage.tempDir(context), prefix + item.id.replace(':', '_'))
        }

        private fun partFile(tempBase: File, kind: String, url: String): File {
            val uri = try { android.net.Uri.parse(url) } catch (_: Exception) { null }
            val itag = uri?.getQueryParameter("itag").orEmpty()
            val clen = uri?.getQueryParameter("clen").orEmpty()
            val key = (itag + "_" + clen).ifBlank { url.hashCode().toString() }
            return File(tempBase.path + "-" + kind + "-" + key)
        }

        private fun deleteTemp(tempBase: File) {
            tempBase.parentFile?.listFiles()?.forEach { f ->
                if (f.name.startsWith(tempBase.name + "-")) f.delete()
            }
        }

        /** Removes a download's file and leftovers. */
        fun deleteFiles(context: Context, item: OfflineItemEntity) {
            OfflineStorage.delete(context, item.location)
            deleteTemp(tempBaseFor(context, item))
        }
    }
}
