package com.example.nativeplayer

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.example.download.NewPipeSupport
import com.example.download.RangeFetcher
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

/**
 * Reads a YouTube stream address for the native player in ranges of about 30 s of the stream
 * ([NativeAddressRule.requestBytes], 256 KB to 1 MiB), one request after the other, as the app's
 * downloads do (RangeFetcher: YouTube slows down or refuses large single requests for these
 * token-free addresses). A seek opens again at the new position.
 *
 * The address comes from the open's [NativeStreamAddresses] ([addresses]): YouTube serves some
 * extractions' addresses only for the first minute of the video, so a refused address (403, 410)
 * is renewed there and the same range asked again from the fresh one; the refused answer is closed
 * before that wait. A renewal that got no answer ends the read as a network error (the player
 * waits for the network); a load cancelled while it waited ends there. Without a renewal left
 * (or without [addresses]; not after YouTube's bot check) it tries the other user agent once
 * (the client's own for addresses of NewPipe's visionOS client, which NewPipe's player sends,
 * else the desktop one), then ends with
 * Media3's InvalidResponseCodeException, which the player reports as a bad HTTP status at once
 * ([NativeLoadErrorPolicy]): the native player then hands the video to the page
 * ([NativeFallbackRule]). Data goes through NewPipeSupport's OkHttp client, so Diagnostics'
 * "Data this session" counts it.
 */
@OptIn(UnstableApi::class)
class ChunkedStreamDataSource(
    private val client: OkHttpClient,
    private val addresses: NativeStreamAddresses? = null
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(private val client: OkHttpClient, private val addresses: NativeStreamAddresses? = null) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedStreamDataSource(client, addresses)
    }

    private var dataSpec: DataSpec? = null
    private var uri: Uri? = null
    private var url = ""
    private var userAgent = NewPipeSupport.USER_AGENT
    private var triedOtherAgent = false
    private var requestBytes = NativeAddressRule.MAX_REQUEST_BYTES
    /** The next byte to read (from the file's start). */
    private var position = 0L
    /** One past the last byte to read; -1 while not known. */
    private var end = -1L
    private var body: InputStream? = null
    private var response: Response? = null
    private var chunkLeft = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        uri = dataSpec.uri
        url = addresses?.current(dataSpec.uri.toString()) ?: dataSpec.uri.toString()
        triedOtherAgent = false
        userAgent = agentFor(url)
        requestBytes = NativeAddressRule.requestBytes(url)
        transferInitializing(dataSpec)
        position = dataSpec.position
        val total = RangeFetcher.contentLengthFromUrl(url)
        end = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> position + dataSpec.length
            total > 0 -> total
            else -> -1L
        }
        if (end in 0..position) {
            opened = true
            transferStarted(dataSpec)
            return 0L
        }
        openChunk(dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        opened = true
        transferStarted(dataSpec)
        return if (end >= 0) end - position else C.LENGTH_UNSET.toLong()
    }

    private fun agentFor(address: String): String =
        if (NewPipeSupport.isVisionOsUrl(address)) NewPipeSupport.visionOsUserAgent() else NewPipeSupport.USER_AGENT

    private fun openChunk(spec: DataSpec, type: Int) {
        closeBody()
        val last = if (end >= 0) min(position + requestBytes, end) - 1 else position + requestBytes - 1
        while (true) {
            val request = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
                .header("Range", "bytes=$position-$last")
                .build()
            val t0 = android.os.SystemClock.elapsedRealtime()
            val r = try {
                client.newCall(request).execute()
            } catch (e: IOException) {
                NativeNetLog.request(url, "$position-$last", userAgent, -1, android.os.SystemClock.elapsedRealtime() - t0, e.javaClass.simpleName)
                throw HttpDataSource.HttpDataSourceException.createForIOException(e, spec, type)
            }
            val code = r.code
            if (NativeNetLog.enabled) {
                NativeNetLog.request(
                    url, "$position-$last", userAgent, code, android.os.SystemClock.elapsedRealtime() - t0,
                    headers = if (code >= 400) NativeNetLog.headers(r.headers) else ""
                )
            }
            if (NativeAddressRule.refused(code)) {
                // Closed before the wait for a renewal (up to 15 s): its connection goes back to the pool.
                val headers = r.headers.toMultimap()
                val message = r.message
                r.close()
                // A fresh address for this stream (the same file), or the other user agent once.
                val renewal = addresses?.renew(url)
                when (renewal) {
                    is NativeStreamAddresses.Renewed.Address -> {
                        url = renewal.url
                        userAgent = agentFor(renewal.url)
                        triedOtherAgent = false
                        continue
                    }
                    // The renewal got no answer: a network error (the player waits for the network).
                    is NativeStreamAddresses.Renewed.NoNetwork ->
                        throw HttpDataSource.HttpDataSourceException.createForIOException(renewal.error, spec, type)
                    else -> Unit
                }
                // Cancelled while it waited (a seek, a stop): nothing more to ask.
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("cancelled while renewing")
                if (code == 403 && !triedOtherAgent && renewal != NativeStreamAddresses.Renewed.BotCheck) {
                    triedOtherAgent = true
                    userAgent = if (userAgent == NewPipeSupport.USER_AGENT) NewPipeSupport.visionOsUserAgent() else NewPipeSupport.USER_AGENT
                    continue
                }
                // Refused for good: told now, while the buffer still plays (the page prepares).
                addresses?.refusedForGood(code)
                throw HttpDataSource.InvalidResponseCodeException(code, message, null, headers, spec, ByteArray(0))
            }
            if (code == 416 && end < 0) {
                // Asked past the end of a file of unknown length: it ends here.
                r.close()
                end = position
                chunkLeft = 0
                return
            }
            // 200 only for a read from the start (the server sent the whole file).
            if (code != 206 && !(code == 200 && position == 0L)) {
                val headers = r.headers.toMultimap()
                val message = r.message
                r.close()
                throw HttpDataSource.InvalidResponseCodeException(code, message, null, headers, spec, ByteArray(0))
            }
            val b = r.body ?: run {
                r.close()
                throw HttpDataSource.HttpDataSourceException("Empty response", spec, androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED, type)
            }
            if (end < 0) {
                end = RangeFetcher.totalFromContentRange(r.header("Content-Range")) ?: if (code == 200 && b.contentLength() > 0) b.contentLength() else -1L
            }
            // Served past the first minute: not a limited address (the renewal budget starts again).
            addresses?.served(url, if (code == 200) end - 1 else last)
            response = r
            body = b.byteStream()
            chunkLeft = if (code == 200) Long.MAX_VALUE else last - position + 1
            return
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val spec = dataSpec ?: return C.RESULT_END_OF_INPUT
        var emptyAnswers = 0
        while (true) {
            if (end in 0..position) return C.RESULT_END_OF_INPUT
            if (body == null || chunkLeft <= 0L) {
                openChunk(spec, HttpDataSource.HttpDataSourceException.TYPE_READ)
                if (end in 0..position) return C.RESULT_END_OF_INPUT
            }
            val stream = body ?: return C.RESULT_END_OF_INPUT
            val want = min(length.toLong(), chunkLeft).toInt()
            val n = try {
                stream.read(buffer, offset, want)
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(e, spec, HttpDataSource.HttpDataSourceException.TYPE_READ)
            }
            if (n < 0) {
                // The answer ended: a whole-file answer is complete; a range answer cut short reads
                // on from where it stopped with the next request (not forever: a server that keeps
                // answering with nothing is an error).
                if (chunkLeft == Long.MAX_VALUE) {
                    end = position
                    return C.RESULT_END_OF_INPUT
                }
                closeBody()
                chunkLeft = 0L
                if (++emptyAnswers > 2) {
                    throw HttpDataSource.HttpDataSourceException(
                        "Empty answers", spec, androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        HttpDataSource.HttpDataSourceException.TYPE_READ
                    )
                }
                continue
            }
            position += n
            if (chunkLeft != Long.MAX_VALUE) chunkLeft -= n
            if (NativeNetLog.enabled) NativeNetLog.bytes(url, n)
            bytesTransferred(n)
            return n
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closeBody()
        if (opened) {
            opened = false
            transferEnded()
        }
        dataSpec = null
    }

    private fun closeBody() {
        try { body?.close() } catch (_: IOException) {}
        response?.close()
        body = null
        response = null
    }
}
