package com.example.nativeplayer

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Media3's retries, without the ones that cannot help: an address YouTube refuses (403, 404, 410)
 * stays refused (found 27 Dec 2026: four tries over 3 s, then the fallback, 6-7 s after the tap),
 * and [ChunkedStreamDataSource] has already asked a renewed one ([NativeStreamAddresses]). Such an
 * error ends the load at once, so the page's player takes over without the wait. Network errors
 * and other answers are retried as before.
 */
@OptIn(UnstableApi::class)
class NativeLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (refusedAddress(loadErrorInfo.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)

    companion object {
        /** True for an HTTP answer refusing the address itself (anywhere in the cause chain). */
        fun refusedAddress(error: Throwable?): Boolean {
            var e = error
            var depth = 0
            while (e != null && depth++ < 8) {
                if (e is HttpDataSource.InvalidResponseCodeException) return e.responseCode in REFUSED
                e = e.cause
            }
            return false
        }

        private val REFUSED = setOf(403, 404, 410)
    }
}
