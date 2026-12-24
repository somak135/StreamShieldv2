package com.example.update

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One notice from `notice.json` (a note the owner writes on GitHub when YouTube breaks
 * something, e.g. "Videos may not start since YouTube's change; fixed in version 48").
 *
 * [platform] is "app", "extension" or "all" (missing: "all"); [fixedIn] an app versionCode (0:
 * none), shown only to older builds; [until] an ISO date ("2027-01-31", "" = none), the last day
 * it is shown.
 */
data class ReleaseNotice(
    val id: String,
    val text: String,
    val platform: String = "all",
    val fixedIn: Int = 0,
    val until: String = ""
)

/**
 * Which release notice the app shows (the contract shared with the extension): `notice.json` at
 * the repo's root, `{"notices":[{"id","text","platform","fixedIn","until"}]}`. Only id and text
 * are required; unknown fields are ignored; a missing or broken file means no notice. The app
 * shows the first notice for "app" or "all" that is not past its `until`, is not fixed in this
 * build (`fixedIn` > this versionCode, when given) and was not dismissed (by id). It is fetched
 * with the daily update check; editing the file on GitHub starts no build.
 */
object NoticeRule {
    /** raw.githubusercontent.com: plain file contents, CORS open (the extension reads it too). */
    const val NOTICE_URL = "https://raw.githubusercontent.com/somak135/StreamShieldv2/main/notice.json"
    /** Longer text is cut (a notice is one or two sentences). */
    const val MAX_TEXT = 400
    /** The file is a few hundred bytes; more than this is not ours. */
    const val MAX_BYTES = 64L * 1024
    /** How many dismissed ids are remembered (oldest dropped first). */
    const val KEEP_DISMISSED = 50

    private val ISO_DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /**
     * The notices in [json], in the file's order; a broken file gives none. A notice without an
     * id or text is skipped, and so is one whose `until` is not a date (it could not be timed out).
     */
    fun parse(json: String): List<ReleaseNotice> = try {
        val list = JSONObject(json).optJSONArray("notices")
        if (list == null) emptyList() else buildList {
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val id = o.optString("id").trim().take(100)
                val text = o.optString("text").trim().replace(Regex("\\s+"), " ").take(MAX_TEXT)
                if (id.isEmpty() || text.isEmpty() || o.isNull("id") || o.isNull("text")) continue
                val until = if (o.has("until") && !o.isNull("until")) o.optString("until").trim() else ""
                if (until.isNotEmpty() && !ISO_DAY.matches(until)) continue
                // A fixedIn that is not a positive whole number is ignored (not a reason to hide).
                val fixedIn = when (val v = o.opt("fixedIn")) {
                    is Number -> if (v.toDouble() == v.toInt().toDouble()) v.toInt() else 0
                    is String -> v.trim().toIntOrNull() ?: 0
                    else -> 0
                }
                val platform = if (o.has("platform") && !o.isNull("platform")) o.optString("platform").trim().lowercase() else "all"
                add(ReleaseNotice(id, text, platform.ifEmpty { "all" }, fixedIn.coerceAtLeast(0), until))
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Whether [notice] is for this app build on [today] ("yyyy-MM-dd", local). */
    fun appliesToApp(notice: ReleaseNotice, installedCode: Int, today: String): Boolean =
        (notice.platform == "app" || notice.platform == "all") &&
            (notice.fixedIn <= 0 || installedCode < notice.fixedIn) &&
            (notice.until.isEmpty() || today <= notice.until)

    /** The notice the You tab and Settings show, or null. */
    fun pick(notices: List<ReleaseNotice>, installedCode: Int, today: String, dismissed: Collection<String>): ReleaseNotice? =
        notices.firstOrNull { it.id !in dismissed && appliesToApp(it, installedCode, today) }

    /** Today on this phone's calendar, as `until` is written. */
    fun today(now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    /** The list as JSON (kept between starts; read back with [parse]). */
    fun toJson(notices: List<ReleaseNotice>): String = JSONObject().put(
        "notices",
        org.json.JSONArray().apply {
            notices.forEach { n ->
                put(
                    JSONObject().put("id", n.id).put("text", n.text).put("platform", n.platform)
                        .apply { if (n.fixedIn > 0) put("fixedIn", n.fixedIn) }
                        .apply { if (n.until.isNotEmpty()) put("until", n.until) }
                )
            }
        }
    ).toString()
}
