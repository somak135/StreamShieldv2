package com.example.scrobble

import com.example.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * ListenBrainz's API (https://listenbrainz.readthedocs.io, "core" endpoints): the token check and
 * `submit-listens`, with the user's own token in the `Authorization: Token …` header. Blocking:
 * call from a background thread. The token is never logged or put in an address.
 */
class ListenBrainzClient(
    private val http: OkHttpClient = defaultHttp,
    private val baseUrl: String = apiBase(),
    private val userAgent: String = USER_AGENT
) {
    /** What `validate-token` said. */
    sealed interface TokenCheck {
        data class Valid(val userName: String) : TokenCheck
        /** ListenBrainz does not know the token. */
        data object Invalid : TokenCheck
        /** No answer (no connection, a server error): nothing is known. */
        data object Failed : TokenCheck
    }

    /** What `submit-listens` said. */
    sealed interface Submit {
        /** Taken; [waitMs] before the next call (ListenBrainz's rate limit said so), else 0. */
        data class Sent(val waitMs: Long = 0L) : Submit
        /** 400: ListenBrainz refuses these listens as they are; sending them again cannot help. */
        data object Rejected : Submit
        /** 401: the token is not (or no longer) valid. */
        data object SignedOut : Submit
        /** 429, a server error or no connection: try again later, after [afterMs] if known (-1: not said). */
        data class Retry(val afterMs: Long = -1L) : Submit
    }

    /** A token that cannot be one ([cleanToken] refuses it) is [TokenCheck.Invalid], unasked. */
    fun validate(token: String): TokenCheck {
        val clean = cleanToken(token) ?: return TokenCheck.Invalid
        return try {
            // Built inside the try: OkHttp refuses a header value it cannot send by throwing.
            val request = Request.Builder()
                .url("$baseUrl/1/validate-token")
                .header("Authorization", "Token $clean")
                .header("User-Agent", userAgent)
                .build()
            http.newCall(request).execute().use { response ->
                when {
                    response.code == 401 || response.code == 400 -> TokenCheck.Invalid
                    !response.isSuccessful -> TokenCheck.Failed
                    else -> {
                        val json = JSONObject(response.body?.string().orEmpty())
                        val name = json.optString("user_name")
                        if (json.optBoolean("valid") && name.isNotBlank()) TokenCheck.Valid(name) else TokenCheck.Invalid
                    }
                }
            }
        } catch (_: Exception) {
            TokenCheck.Failed
        }
    }

    /** A token that cannot be one is [Submit.SignedOut] (Settings then asks for a token again), unsent. */
    fun submit(token: String, type: ListenType, listens: List<Listen>): Submit {
        if (listens.isEmpty()) return Submit.Sent()
        val clean = cleanToken(token) ?: return Submit.SignedOut
        return try {
            val request = Request.Builder()
                .url("$baseUrl/1/submit-listens")
                .header("Authorization", "Token $clean")
                .header("User-Agent", userAgent)
                .post(ScrobbleRule.submitBody(type, listens).toRequestBody(JSON))
                .build()
            http.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> Submit.Sent(rateLimitWaitMs(response))
                    response.code == 401 -> Submit.SignedOut
                    response.code == 400 -> Submit.Rejected
                    else -> Submit.Retry(retryAfterMs(response))
                }
            }
        } catch (_: Exception) {
            Submit.Retry()
        }
    }

    companion object {
        const val BASE_URL = "https://api.listenbrainz.org"
        /** Where people find their token (ListenBrainz → Settings). */
        const val TOKEN_PAGE = "https://listenbrainz.org/settings/"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val USER_AGENT = "StreamShield/${BuildConfig.VERSION_NAME} (Android)"

        private val defaultHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        /**
         * Test builds of the app only: a stand-in for ListenBrainz
         * (`-PlistenBrainzBaseUrl=http://10.0.2.2:8767`). Empty in every other build, so published
         * builds always talk to api.listenbrainz.org.
         */
        fun apiBase(
            configured: String = BuildConfig.LISTENBRAINZ_BASE_URL,
            testBuild: Boolean = BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG
        ): String {
            val base = configured.trim().trimEnd('/')
            return if (testBuild && (base.startsWith("http://") || base.startsWith("https://"))) base else BASE_URL
        }

        /**
         * A pasted token as it can be sent: without spaces, line breaks and invisible characters
         * (a zero-width space or byte-order mark copied with it); null when nothing is left, or
         * when something remains that a header cannot carry (ListenBrainz's tokens are letters,
         * digits and dashes): OkHttp would refuse it by throwing.
         */
        fun cleanToken(raw: String): String? {
            val clean = raw.filterNot {
                Character.isWhitespace(it) || Character.isSpaceChar(it) || Character.getType(it) == Character.FORMAT.toInt()
            }
            return clean.takeIf { it.isNotEmpty() && it.all { c -> c in '!'..'~' } }
        }

        /** No calls left in ListenBrainz's window: wait until it opens again. */
        internal fun rateLimitWaitMs(response: Response): Long {
            val remaining = response.header("X-RateLimit-Remaining")?.trim()?.toIntOrNull() ?: return 0L
            if (remaining > 0) return 0L
            return seconds(response.header("X-RateLimit-Reset-In"))?.times(1000L) ?: 0L
        }

        /** `Retry-After` (seconds), else when ListenBrainz's window opens again, else -1. */
        internal fun retryAfterMs(response: Response): Long =
            (seconds(response.header("Retry-After")) ?: seconds(response.header("X-RateLimit-Reset-In")))?.times(1000L) ?: -1L

        private fun seconds(value: String?): Long? = value?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 }?.let { Math.ceil(it).toLong() }
    }
}
