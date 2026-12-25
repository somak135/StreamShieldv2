package com.example.engine

/**
 * What the app does with one SponsorBlock category: skip it automatically, show a "Skip ..."
 * button on the video while it plays ([BUTTON]), only mark it on the seek bar ([MARK], the
 * highlight's "show"), or nothing ([OFF]: not even looked up). [key] is the stored value and the
 * value shield.js reads in `config.sponsorModes`.
 */
enum class SponsorMode(val key: String, val label: String) {
    SKIP("skip", "Skip"),
    BUTTON("button", "Button"),
    MARK("mark", "Show"),
    OFF("off", "Off");

    companion object {
        fun of(key: String?): SponsorMode? = entries.firstOrNull { it.key == key }
    }
}

/**
 * One of SponsorBlock's categories ([key] is SponsorBlock's own name) as Settings shows it: a
 * [title], a one-line [description], the [chipName] used in "Skip intro" / "Skipped intro" on the
 * video and in the app's banner, SponsorBlock's own seek-bar [color] (ARGB), the [default] mode
 * and the modes it can have ([choices]).
 */
data class SponsorCategory(
    val key: String,
    val title: String,
    val description: String,
    val chipName: String,
    val color: Long,
    val default: SponsorMode,
    val choices: List<SponsorMode> = SKIP_CHOICES
)

private val SKIP_CHOICES = listOf(SponsorMode.SKIP, SponsorMode.BUTTON, SponsorMode.OFF)

/**
 * SponsorBlock's categories and the app's choice for each (Settings → SponsorBlock, December 2026,
 * the owner's selection): sponsor, self-promotion, subscribe reminders and the non-music part of
 * music videos are skipped automatically; intros, end cards and previews get a button; filler is
 * off; the highlight is a mark on the seek bar only (never skipped to). The chip names must match
 * `SPONSOR_NAMES` in shield.js (the page writes the chips), and so must the colours and defaults
 * (`SPONSOR_COLORS`, `SPONSOR_DEFAULT_MODES`; SponsorBlockTest compares them).
 */
object SponsorCategories {

    const val HIGHLIGHT = "poi_highlight"

    val ALL: List<SponsorCategory> = listOf(
        SponsorCategory("sponsor", "Sponsor", "Paid promotions and sponsored reads", "sponsor", 0xFF00D400, SponsorMode.SKIP),
        SponsorCategory("selfpromo", "Self-promotion", "The creator's merch, Patreon, other channels", "self-promo", 0xFFFFFF00, SponsorMode.SKIP),
        SponsorCategory("interaction", "Subscribe reminders", "\"Like and subscribe\" and similar asks", "reminder", 0xFFCC00FF, SponsorMode.SKIP),
        SponsorCategory("intro", "Intro", "Intro animations and pauses", "intro", 0xFF00FFFF, SponsorMode.BUTTON),
        SponsorCategory("outro", "End cards and credits", "What comes after the video ends", "end cards", 0xFF0202ED, SponsorMode.BUTTON),
        SponsorCategory("preview", "Preview and recap", "What's coming up or what happened before", "preview", 0xFF008FD6, SponsorMode.BUTTON),
        SponsorCategory("music_offtopic", "Non-music part", "Talking and scenes in music videos", "non-music part", 0xFFFF9900, SponsorMode.SKIP),
        SponsorCategory("filler", "Tangents and jokes", "Asides that are not the main topic", "tangent", 0xFF7300FF, SponsorMode.OFF),
        SponsorCategory(HIGHLIGHT, "Highlight", "Where the main part starts: a mark only", "highlight", 0xFFFF1684, SponsorMode.MARK,
            choices = listOf(SponsorMode.MARK, SponsorMode.OFF))
    )

    private val byKey = ALL.associateBy { it.key }

    fun category(key: String): SponsorCategory? = byKey[key]

    /** Every category's default mode. */
    val DEFAULT_MODES: Map<String, SponsorMode> = ALL.associate { it.key to it.default }

    /**
     * The choices the user made, from their stored form ("sponsor=skip,intro=off"): unknown
     * categories and modes a category cannot have are dropped. Only explicit choices are stored, so
     * a category never touched follows its default (also a default changed in a later version).
     */
    fun parse(stored: String?): Map<String, SponsorMode> {
        if (stored.isNullOrBlank()) return emptyMap()
        val chosen = LinkedHashMap<String, SponsorMode>()
        stored.split(',').forEach { pair ->
            val key = pair.substringBefore('=').trim()
            val mode = SponsorMode.of(pair.substringAfter('=', "").trim()) ?: return@forEach
            val category = byKey[key] ?: return@forEach
            if (mode in category.choices) chosen[key] = mode
        }
        return chosen
    }

    /** [choices] in their stored form, in the categories' order (invalid entries dropped). */
    fun encode(choices: Map<String, SponsorMode>): String =
        ALL.mapNotNull { c -> choices[c.key]?.takeIf { it in c.choices }?.let { "${c.key}=${it.key}" } }.joinToString(",")

    /** Every category's mode: the user's [choices] where valid, else the default. */
    fun modes(choices: Map<String, SponsorMode>): Map<String, SponsorMode> =
        ALL.associate { c -> c.key to (choices[c.key]?.takeIf { it in c.choices } ?: c.default) }

    /** [choices] with [key] set to [mode]; unchanged if the category cannot have that mode. */
    fun with(choices: Map<String, SponsorMode>, key: String, mode: SponsorMode): Map<String, SponsorMode> {
        val category = byKey[key] ?: return choices
        if (mode !in category.choices) return choices
        return parse(encode(choices + (key to mode)))
    }

    /** The categories to look up: every one not [SponsorMode.OFF], in the categories' order. */
    fun lookedUp(modes: Map<String, SponsorMode>): List<String> =
        ALL.filter { (modes[it.key] ?: it.default) != SponsorMode.OFF }.map { it.key }

    /**
     * Setting [category] to [mode] needs a new lookup for the video playing only when it turns a
     * category on that the video was not looked up for ([lookedUp]); Skip ↔ Button and turning
     * one off change only the page's config.
     */
    fun needsLookup(category: String, mode: SponsorMode, lookedUp: List<String>): Boolean =
        mode != SponsorMode.OFF && category !in lookedUp

    /** The page's name for [key] in "Skipped sponsor"; the key itself for one the app does not know. */
    fun chipName(key: String): String = byKey[key]?.chipName ?: key
}

/**
 * What the page reports through `onSponsorSkipped` (shield.js, JSON): [kind] "auto" (skipped by
 * itself), "mute" (muted by itself), "button" (the "Skip ..." chip was tapped) or "undo" (an
 * automatic skip or mute was undone); the [videoId], [category], segment [id] and [seconds]
 * skipped; [chip] tells whether the page showed its Undo chip (else the app's banner offers it).
 */
data class SponsorEvent(
    val kind: String,
    val videoId: String,
    val category: String,
    val id: String,
    val seconds: Int,
    val chip: Boolean
) {
    /**
     * The app's banner offers Undo: an automatic skip or mute the page showed no Undo chip for
     * (the floating card, the mini-player, YouTube Music's minimized player), while the app is on
     * screen and not in PiP (hidden, there is nobody to tap it).
     */
    fun offersBannerUndo(appVisible: Boolean, pip: Boolean): Boolean =
        (kind == "auto" || kind == "mute") && !chip && appVisible && !pip

    /** An Undo (from the page's chip or the banner) ends the banner's Undo. */
    val endsBannerUndo: Boolean get() = kind == "undo"

    /** The banner's text: "Skipped sponsor (12 s)". */
    fun bannerText(): String =
        (if (kind == "mute") "Muted " else "Skipped ") + SponsorCategories.chipName(category) +
            (if (seconds > 0) " ($seconds s)" else "")

    companion object {
        private val KINDS = setOf("auto", "mute", "button", "undo")

        /** Null for anything that is not such a report (the bridge is reachable from the page). */
        fun parse(json: String?): SponsorEvent? = try {
            val o = org.json.JSONObject(json ?: return null)
            val kind = o.optString("kind")
            if (kind !in KINDS) null
            else SponsorEvent(
                kind = kind,
                videoId = o.optString("v").take(32),
                category = o.optString("c").take(32),
                id = o.optString("id").take(32),
                seconds = o.optInt("len").coerceIn(0, 24 * 3600),
                chip = o.optBoolean("chip")
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Settings → Diagnostics: SponsorBlock on the last video. [found] parts that are skipped or get a
 * button ([categories]: "sponsor 2, intro 1"), whether it has a [highlight], what was [skipped]
 * automatically, by button ([buttons]) and [undone]; [failed] when SponsorBlock gave no answer.
 */
data class SponsorDiagnostics(
    val videoId: String,
    val found: Int = 0,
    val categories: String = "",
    val highlight: Boolean = false,
    val skipped: Int = 0,
    val buttons: Int = 0,
    val undone: Int = 0,
    val failed: Boolean = false
) {
    /** One line for Diagnostics. */
    fun summary(): String = when {
        failed -> "no answer from SponsorBlock"
        found == 0 -> if (highlight) "a highlight only" else "nothing marked"
        else -> buildString {
            append(found).append(if (found == 1) " part" else " parts")
            if (categories.isNotBlank()) append(" (").append(categories).append(')')
            if (highlight) append(", a highlight")
            append(" · ").append(skipped).append(" skipped")
            if (buttons > 0) append(" · ").append(buttons).append(" by button")
            if (undone > 0) append(" · ").append(undone).append(" undone")
        }
    }

    /** Counted with the page's [event] (another video's events are not this video's). */
    fun after(event: SponsorEvent): SponsorDiagnostics =
        if (event.videoId != videoId) this
        else when (event.kind) {
            "auto", "mute" -> copy(skipped = skipped + 1)
            "button" -> copy(buttons = buttons + 1)
            "undo" -> copy(undone = undone + 1)
            else -> this
        }

    companion object {
        /** Diagnostics for a fresh lookup of [videoId]. */
        fun of(videoId: String, lookup: SponsorLookup): SponsorDiagnostics {
            val parts = lookup.segments.filter { it.action == "skip" || it.action == "mute" }
            val counts = parts.groupingBy { it.category }.eachCount()
            return SponsorDiagnostics(
                videoId = videoId,
                found = parts.size,
                categories = counts.entries.joinToString(", ") { "${SponsorCategories.chipName(it.key)} ${it.value}" },
                highlight = lookup.segments.any { it.action == "poi" },
                failed = lookup.failed
            )
        }
    }
}
