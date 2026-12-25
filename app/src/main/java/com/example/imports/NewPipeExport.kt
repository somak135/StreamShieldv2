package com.example.imports

import com.example.data.SubscriptionEntity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Subscriptions as NewPipe exports them (`newpipe_subscriptions_<yyyyMMddHHmm>.json`), which
 * NewPipe, Tubular, PipePipe, LibreTube and FreeTube all import:
 *
 * ```
 * {"app_version":"0.28.0","app_version_int":1001,
 *  "subscriptions":[{"service_id":0,"url":"https://www.youtube.com/channel/UC…","name":"…"}]}
 * ```
 *
 * Exactly these keys: NewPipe's current reader (kotlinx.serialization without
 * `ignoreUnknownKeys`) refuses a file with any other. `service_id` 0 is YouTube; the address must
 * be the `/channel/UC…` form (FreeTube takes the id from exactly that). NewPipe looks each channel
 * up when importing, so the names only show until then. The version fields are what NewPipe
 * writes; their values are not checked by any reader.
 */
object NewPipeExport {
    const val APP_VERSION = "0.28.0"
    const val APP_VERSION_INT = 1001

    fun subscriptionsJson(subscriptions: List<SubscriptionEntity>): String {
        val list = JSONArray()
        for (s in subscriptions.sortedBy { it.name.lowercase(Locale.ROOT) }) {
            if (!YouTubeRefs.CHANNEL_ID.matches(s.channelId)) continue
            list.put(
                JSONObject()
                    .put("service_id", 0)
                    .put("url", "https://www.youtube.com/channel/${s.channelId}")
                    .put("name", s.name)
            )
        }
        return JSONObject()
            .put("app_version", APP_VERSION)
            .put("app_version_int", APP_VERSION_INT)
            .put("subscriptions", list)
            .toString()
    }

    fun defaultFileName(now: Long = System.currentTimeMillis()): String =
        "newpipe_subscriptions_" + SimpleDateFormat("yyyyMMddHHmm", Locale.US).format(Date(now)) + ".json"
}
