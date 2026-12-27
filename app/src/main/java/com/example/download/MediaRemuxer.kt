package com.example.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Copies the samples of downloaded streams into one file with Android's MediaExtractor and
 * MediaMuxer (no re-encoding): video + audio into an MP4 or WebM, a single YouTube audio stream
 * (a fragmented MP4) into a regular .m4a that every music player reads, or YouTube's Opus audio
 * (WebM) into an Ogg Opus file (.opus, Android 10+, [Container.OGG]).
 */
object MediaRemuxer {

    /** Android has an Ogg muxer (MUXER_OUTPUT_OGG) from Android 10. */
    val canWriteOgg: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** How far the Ogg file's length may be from the source's (microseconds). */
    private const val OPUS_LENGTH_SLACK_US = 2_000_000L

    /**
     * Throws unless [output] (an Ogg file just written from [source]) reads back as one Opus track
     * about as long as the source: the muxer can finish "successfully" yet write a file players
     * cannot read (an older Android's Ogg writer, a missing Opus header), and such a file must not
     * reach the Music folder (the caller keeps the .webm instead).
     */
    fun checkOggOpus(output: File, source: File) {
        val out = probe(output)
        val src = probe(source)
        if (!opusLooksRight(out.tracks, out.mime, out.durationUs, src.durationUs)) {
            output.delete()
            throw IOException(
                "The Ogg file did not read back (${out.tracks} tracks, ${out.mime}, ${out.durationUs} us of ${src.durationUs} us)"
            )
        }
    }

    /**
     * [checkOggOpus]'s rule: exactly one track, Opus, with a length; within
     * [OPUS_LENGTH_SLACK_US] of the source when the source's length is known.
     */
    internal fun opusLooksRight(tracks: Int, mime: String, outUs: Long, sourceUs: Long): Boolean {
        if (tracks != 1 || mime != MediaFormat.MIMETYPE_AUDIO_OPUS || outUs <= 0L) return false
        return sourceUs <= 0L || kotlin.math.abs(outUs - sourceUs) <= OPUS_LENGTH_SLACK_US
    }

    private class Probe(val tracks: Int, val mime: String, val durationUs: Long)

    /** The file's track count, its first track's type and its length (-1 when unknown). */
    private fun probe(file: File): Probe {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val tracks = extractor.trackCount
            val format = if (tracks > 0) extractor.getTrackFormat(0) else null
            val mime = format?.getString(MediaFormat.KEY_MIME).orEmpty()
            var duration = if (format != null && format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                -1L
            }
            if (duration <= 0L) duration = retrieverDurationUs(file)
            Probe(tracks, mime, duration)
        } catch (_: Exception) {
            Probe(0, "", -1L)
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun retrieverDurationUs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1000L) ?: -1L
        } catch (_: Exception) {
            -1L
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun remux(inputs: List<File>, output: File, container: Container) {
        val outputFormat = when (container) {
            Container.WEBM -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            Container.OGG -> {
                if (!canWriteOgg) throw IOException("Ogg needs Android 10")
                MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
            }
            Container.MP4 -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }
        if (output.exists()) output.delete()
        val extractors = mutableListOf<MediaExtractor>()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val m = MediaMuxer(output.absolutePath, outputFormat)
            muxer = m
            val muxerTracks = IntArray(inputs.size)
            var maxSample = 1 shl 20
            var hasVideo = false
            inputs.forEachIndexed { i, file ->
                val extractor = MediaExtractor()
                extractors.add(extractor)
                extractor.setDataSource(file.absolutePath)
                val track = (0 until extractor.trackCount).firstOrNull { index ->
                    val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                    mime.startsWith("video/") || mime.startsWith("audio/")
                } ?: throw IOException("No audio or video in ${file.name}")
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                if (format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) hasVideo = true
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxSample = max(maxSample, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                muxerTracks[i] = m.addTrack(format)
            }
            m.start()
            started = true

            val buffer = ByteBuffer.allocateDirect(max(maxSample, if (hasVideo) 8 shl 20 else 1 shl 20))
            val info = MediaCodec.BufferInfo()
            val finished = BooleanArray(inputs.size)
            // Some audio starts slightly before zero (encoder delay); shift such a track so no
            // timestamp is negative.
            val offsets = LongArray(inputs.size) { i -> (-extractors[i].sampleTime).coerceAtLeast(0L) }
            while (true) {
                // Interleave by time: always write the track whose next sample comes first.
                var next = -1
                var nextTime = Long.MAX_VALUE
                for (i in extractors.indices) {
                    if (finished[i]) continue
                    if (extractors[i].sampleTrackIndex < 0) {
                        finished[i] = true
                        continue
                    }
                    val time = extractors[i].sampleTime + offsets[i]
                    if (time < nextTime) {
                        nextTime = time
                        next = i
                    }
                }
                if (next < 0) break
                val extractor = extractors[next]
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    finished[next] = true
                    continue
                }
                val keyFrame = (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                val time = (extractor.sampleTime + offsets[next]).coerceAtLeast(0L)
                info.set(0, size, time, if (keyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                m.writeSampleData(muxerTracks[next], buffer, info)
                extractor.advance()
            }
            m.stop()
            started = false
        } catch (e: Exception) {
            output.delete()
            throw if (e is IOException) e else IOException("Could not merge the streams: ${e.message}", e)
        } finally {
            extractors.forEach { runCatching { it.release() } }
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }
}
