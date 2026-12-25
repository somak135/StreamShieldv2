package com.example.recommend

import android.webkit.CookieManager
import com.example.download.NewPipeSupport
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.Locale

/** What a YouTube Music home item opens. */
enum class YtmKind { SONG, VIDEO, EPISODE, ALBUM, PLAYLIST, ARTIST, PODCAST, OTHER }

/** One tile or row of a YouTube Music home shelf. */
data class YtmItem(
    val kind: YtmKind,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String,
    val videoId: String = "",
    val playlistId: String = "",
    /** Browse id of an album / playlist / artist / podcast page. */
    val browseId: String = "",
    /** 16:9 picture (videos) instead of a square one. */
    val wide: Boolean = false,
    /** Place in a chart ("1", "2", ...), or "". */
    val rank: String = ""
)

/**
 * A button that opens another YouTube Music page: Explore's "New releases", "Charts", ... (with
 * [icon], YouTube Music's icon name) or a mood or genre (with [stripeColor], ARGB, 0 = none).
 */
data class YtmButton(val title: String, val browseId: String, val params: String, val icon: String = "", val stripeColor: Long = 0L)

/** A YouTube Music page to open: a browse id and its params ("More" on a shelf). */
data class YtmLink(val browseId: String, val params: String = "")

/**
 * A shelf: "Quick picks", "Throwbacks", ... [rows]: songs listed in columns of 4 rows (in a
 * [grid]: one under the other). [buttons]: buttons instead of items. [grid]: shown as a grid down
 * the page rather than a row to swipe. [more]: the page its "More" opens, if any.
 */
data class YtmShelf(
    val title: String,
    val strapline: String,
    val items: List<YtmItem>,
    val rows: Boolean,
    val buttons: List<YtmButton> = emptyList(),
    val grid: Boolean = false,
    val more: YtmLink? = null
)

/** A song's radio, and its "Related" page's browse id ("" if none). */
data class YtmRadio(val songs: List<MusicSong>, val relatedPage: String)

/** A song's "Related" page: its songs ("You might also like" first) and artists (channel id, name). */
data class YtmRelated(val songs: List<MusicSong>, val artists: List<Pair<String, String>>)

/** A mood / genre chip at the top of the home page ("Relax", "Workout", ...). */
data class YtmChip(val title: String, val params: String, val selected: Boolean)

data class YtmPage(
    val chips: List<YtmChip>,
    val shelves: List<YtmShelf>,
    /** Token for the next shelves, or "". */
    val continuation: String,
    val visitorData: String,
    /** The page's own title ("Charts", "Chill"), "" for the home. */
    val title: String = ""
)

/**
 * YouTube Music's own home page (`FEmusic_home`), as the YouTube Music website loads it
 * (InnerTube client WEB_REMIX), without an account: the first shelves with the mood chips, more
 * shelves page by page, and a chip's filtered home. The WebView's YouTube Music cookies are sent
 * along, so the shelves are those of the same (signed-out) visitor that plays music in the app.
 *
 * The response shape was taken from the live site (October 2026): shelves are
 * `musicCarouselShelfRenderer`s holding `musicTwoRowItemRenderer` tiles,
 * `musicResponsiveListItemRenderer` song rows or `musicMultiRowListItemRenderer` podcast
 * episodes; further shelves need the visitor id the first response returns.
 */
object YouTubeMusicHome {
    private const val BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
    private const val SUGGEST_URL = "https://music.youtube.com/youtubei/v1/music/get_search_suggestions?prettyPrint=false"
    private const val NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false"
    private const val HOME = "FEmusic_home"

    /** The first page; [chipParams]: a chip's filter ("" = the whole home). */
    fun fetch(chipParams: String = ""): YtmPage = page(HOME, chipParams)

    /** Explore, the page its buttons open (New releases, Charts, a mood...) and "More" pages. */
    const val EXPLORE = "FEmusic_explore"

    /**
     * Blocking: one of YouTube Music's own pages by browse id (Explore and the pages under it:
     * shapes seen on the live site, December 2026, are the home's shelves plus `gridRenderer`s
     * and `musicNavigationButtonRenderer` buttons).
     */
    fun page(browseId: String, params: String = ""): YtmPage {
        val body = JSONObject().put("context", context("")).put("browseId", browseId)
        if (params.isNotBlank()) body.put("params", params)
        return parse(post(BROWSE_URL, body, ""))
    }

    /** Blocking: YouTube Music's search suggestions for what was typed so far ([parseSuggestions]). */
    fun suggestions(query: String): List<String> {
        val body = JSONObject().put("context", context("")).put("input", query)
        return parseSuggestions(post(SUGGEST_URL, body, ""))
    }

    /**
     * The text suggestions of a `music/get_search_suggestions` answer, as its search box lists
     * them (shape seen on the live site, November and 25 December 2026: a first
     * `searchSuggestionsSectionRenderer` of `searchSuggestionRenderer`s, each with the search it
     * runs in `navigationEndpoint.searchEndpoint.query` and its text in `suggestion.runs`, the
     * typed part bold; a second section of artist / song rows (`musicResponsiveListItemRenderer`),
     * which the app's search screen does not show).
     */
    fun parseSuggestions(root: JSONObject): List<String> =
        root.optJSONArray("contents").objects()
            .flatMap { it.optJSONObject("searchSuggestionsSectionRenderer")?.optJSONArray("contents").objects() }
            .mapNotNull { it.optJSONObject("searchSuggestionRenderer") }
            .map { s ->
                s.optJSONObject("navigationEndpoint")?.optJSONObject("searchEndpoint")?.optString("query")?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: text(s.optJSONObject("suggestion")).trim()
            }
            .filter { it.isNotBlank() }
            .distinct()

    /**
     * Blocking: YouTube Music's radio for a song (`RDAMVM<id>`, what "Start radio" plays), the
     * songs in order without the song itself (shape seen 21 Dec 2026: 50
     * `playlistPanelVideoRenderer`s, ~27 KB; some may sit in a `playlistPanelVideoWrapperRenderer`).
     */
    fun radio(videoId: String): YtmRadio {
        val body = JSONObject().put("context", context("")).put("videoId", videoId)
            .put("playlistId", "RDAMVM$videoId").put("isAudioOnly", true)
        val root = post(NEXT_URL, body, "")
        return YtmRadio(parseRadio(root, videoId), relatedPageOf(root)).also {
            android.util.Log.i("StreamShield", "radio (light): $videoId, ${it.songs.size} songs")
        }
    }

    /** The browse id of a `next` answer's "Related" tab (`MPTRt_...`), or "". */
    fun relatedPageOf(root: JSONObject): String {
        fun walk(node: Any?, depth: Int): String? {
            if (depth > 40) return null
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("MPTRt_") }?.let { return it }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)?.let { return it }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0).orEmpty()
    }

    /**
     * Blocking: a song's "Related" page ([relatedPageOf]; shape seen 21 Dec 2026: "You might also
     * like" songs, recommended playlists, other performances, "Similar artists", the artist's
     * songs): its songs in order and its artists as (channel id, name).
     */
    fun related(browseId: String): YtmRelated = relatedOf(page(browseId))

    fun relatedOf(page: YtmPage): YtmRelated {
        val items = page.shelves.flatMap { it.items }
        val songs = items.filter { (it.kind == YtmKind.SONG || it.kind == YtmKind.VIDEO) && it.videoId.isNotBlank() }
            .map { MusicSong(it.videoId, it.title, it.subtitle.substringBefore(" \u2022 ").trim(), "", 0, 0L, 0L, false, MusicSource.RELATED) }
            .distinctBy { it.videoId }
        val artists = items.filter { it.kind == YtmKind.ARTIST && it.browseId.startsWith("UC") }
            .map { it.browseId to it.title }
            .distinctBy { it.first }
        return YtmRelated(songs, artists)
    }

    /**
     * Blocking: the songs of a YouTube Music playlist in order (its queue, as `next` with the
     * playlist id answers it; the same shape as a radio).
     */
    fun playlistSongs(playlistId: String): List<MusicSong> {
        val body = JSONObject().put("context", context("")).put("playlistId", playlistId).put("isAudioOnly", true)
        return parseRadio(post(NEXT_URL, body, ""), "").also {
            android.util.Log.i("StreamShield", "playlist (light): $playlistId, ${it.size} songs")
        }
    }

    /** A playlist or album tile's playlist id ("" if it has none). */
    fun playlistIdOf(item: YtmItem): String = when {
        item.kind != YtmKind.PLAYLIST && item.kind != YtmKind.ALBUM -> ""
        item.playlistId.isNotBlank() -> item.playlistId
        item.browseId.startsWith("VL") -> item.browseId.removePrefix("VL")
        else -> ""
    }

    /** The songs of a radio (`next`) response, each once, without [seed]. */
    fun parseRadio(root: JSONObject, seed: String): List<MusicSong> {
        val out = LinkedHashMap<String, MusicSong>()
        fun walk(node: Any?, depth: Int) {
            if (depth > 48) return
            when (node) {
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = node.opt(key)
                        if (key == "playlistPanelVideoRenderer" && value is JSONObject) {
                            radioSong(value)?.let { s -> if (s.videoId != seed) out.putIfAbsent(s.videoId, s) }
                        } else {
                            walk(value, depth + 1)
                        }
                    }
                }
            }
        }
        walk(root, 0)
        return out.values.toList()
    }

    private fun radioSong(r: JSONObject): MusicSong? {
        val id = r.optString("videoId")
        if (!Regex("^[A-Za-z0-9_-]{11}$").matches(id)) return null
        val byline = r.optJSONObject("longBylineText")?.optJSONArray("runs").objects()
        val artist = text(r.optJSONObject("shortBylineText")).ifBlank { byline.firstOrNull()?.optString("text").orEmpty() }
        val channelId = byline.firstNotNullOfOrNull { run ->
            run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") }
        }.orEmpty()
        val views = byline.map { it.optString("text") }.firstOrNull { it.contains("view") }.orEmpty()
        return MusicSong(
            videoId = id,
            title = text(r.optJSONObject("title")),
            artist = artist,
            channelId = channelId,
            durationSec = HomeChipRule.parseDuration(text(r.optJSONObject("lengthText"))),
            viewCount = RelatedLists.parseCount(views),
            publishedAt = 0L,
            isShort = false,
            source = MusicSource.RELATED
        )
    }

    /** The shelves after [page] (its [YtmPage.continuation] must not be blank). */
    fun more(page: YtmPage): YtmPage {
        val body = JSONObject().put("context", context(page.visitorData)).put("continuation", page.continuation)
        val next = parse(post(BROWSE_URL, body, page.visitorData))
        return next.copy(chips = page.chips, visitorData = next.visitorData.ifBlank { page.visitorData })
    }

    private fun context(visitorData: String): JSONObject {
        val locale = Locale.getDefault()
        val client = JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", clientVersion())
            .put("hl", locale.language.ifBlank { "en" })
            .put("gl", locale.country.ifBlank { "US" })
        if (visitorData.isNotBlank()) client.put("visitorData", visitorData)
        return JSONObject().put("client", client)
    }

    /** The website's client version for other YouTube Music requests (the Lyrics sheet's). */
    fun webClientVersion(): String = clientVersion()

    /**
     * The website's client version, as NewPipe Extractor finds it (checks its built-in one, else
     * reads YouTube Music's service worker); a recent known one if that fails.
     */
    private fun clientVersion(): String = try {
        NewPipeSupport.ensureInit()
        YoutubeParsingHelper.getYoutubeMusicClientVersion()
    } catch (_: Exception) {
        FALLBACK_CLIENT_VERSION
    }

    /** Seen on music.youtube.com on 30 Oct 2026. */
    private const val FALLBACK_CLIENT_VERSION = "1.20261027.10.00"

    private fun post(url: String, body: JSONObject, visitorData: String): JSONObject {
        NewPipeSupport.ensureInit()
        val version = body.optJSONObject("context")?.optJSONObject("client")?.optString("clientVersion").orEmpty()
        val headers = HashMap<String, List<String>>()
        headers["Origin"] = listOf("https://music.youtube.com")
        headers["Referer"] = listOf("https://music.youtube.com/")
        headers["X-YouTube-Client-Name"] = listOf("67")
        headers["X-YouTube-Client-Version"] = listOf(version)
        if (visitorData.isNotBlank()) headers["X-Goog-Visitor-Id"] = listOf(visitorData)
        webViewCookies()?.let { headers["Cookie"] = listOf(it) }
        val response = NewPipe.getDownloader().postWithContentTypeJson(url, headers, body.toString().toByteArray())
        if (response.responseCode() != 200) throw IllegalStateException("HTTP ${response.responseCode()}")
        return JSONObject(response.responseBody())
    }

    private fun webViewCookies(): String? = try {
        CookieManager.getInstance().getCookie("https://music.youtube.com")?.takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }

    // ---- parsing ------------------------------------------------------------------------------

    fun parse(root: JSONObject): YtmPage {
        val section = root.optJSONObject("continuationContents")?.optJSONObject("sectionListContinuation")
            ?: root.optJSONObject("contents")?.optJSONObject("singleColumnBrowseResultsRenderer")
                ?.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")?.optJSONObject("sectionListRenderer")
            // A song's Related page (MPTRt_...) has its shelves right under contents.
            ?: root.optJSONObject("contents")?.optJSONObject("sectionListRenderer")
        val visitor = root.optJSONObject("responseContext")?.optString("visitorData").orEmpty()
        val title = text(root.optJSONObject("header")?.optJSONObject("musicHeaderRenderer")?.optJSONObject("title"))
        if (section == null) return YtmPage(emptyList(), emptyList(), "", visitor, title)
        val chips = section.optJSONObject("header")?.optJSONObject("chipCloudRenderer")?.optJSONArray("chips")
            .objects().mapNotNull { chip ->
                val c = chip.optJSONObject("chipCloudChipRenderer") ?: return@mapNotNull null
                val params = c.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("params").orEmpty()
                val title = text(c.optJSONObject("text"))
                if (title.isBlank()) null else YtmChip(title, params, c.optBoolean("isSelected"))
            }
        val shelves = section.optJSONArray("contents").objects().mapNotNull { shelf(it) }
        val continuation = section.optJSONArray("continuations")?.optJSONObject(0)?.let { c ->
            c.keys().asSequence().mapNotNull { c.optJSONObject(it)?.optString("continuation") }.firstOrNull { it.isNotBlank() }
        }.orEmpty()
        return YtmPage(chips, shelves, continuation, visitor, title)
    }

    private fun shelf(entry: JSONObject): YtmShelf? {
        // A grid down the page: Explore's buttons, "Moods & moments", a "More" page's albums.
        entry.optJSONObject("gridRenderer")?.let { g ->
            val title = text(g.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")?.optJSONObject("title"))
            val contents = g.optJSONArray("items").objects()
            val buttons = contents.mapNotNull { button(it) }
            val items = contents.mapNotNull { item(it) }
            if (buttons.isEmpty() && items.isEmpty()) return null
            val rows = contents.any { it.has("musicResponsiveListItemRenderer") || it.has("musicMultiRowListItemRenderer") }
            return YtmShelf(title, "", items, rows, buttons = buttons, grid = true)
        }
        // A list down the page (Charts' first section is one, holding only its country menu).
        entry.optJSONObject("musicShelfRenderer")?.let { l ->
            val items = l.optJSONArray("contents").objects().mapNotNull { item(it) }
            if (items.isEmpty()) return null
            return YtmShelf(text(l.optJSONObject("title")), "", items, rows = true, grid = true)
        }
        val s = entry.optJSONObject("musicCarouselShelfRenderer")
            ?: entry.optJSONObject("musicImmersiveCarouselShelfRenderer") ?: return null
        val header = s.optJSONObject("header")?.let {
            it.optJSONObject("musicCarouselShelfBasicHeaderRenderer") ?: it.optJSONObject("musicImmersiveCarouselShelfBasicHeaderRenderer")
        }
        val title = text(header?.optJSONObject("title"))
        val strapline = text(header?.optJSONObject("strapline"))
        val contents = s.optJSONArray("contents").objects()
        val items = contents.mapNotNull { item(it) }
        val buttons = contents.mapNotNull { button(it) }
        if (title.isBlank() || (items.isEmpty() && buttons.isEmpty())) return null
        val rows = contents.any { it.has("musicResponsiveListItemRenderer") || it.has("musicMultiRowListItemRenderer") }
        val more = header?.optJSONObject("moreContentButton")?.optJSONObject("buttonRenderer")
            ?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            ?.let { YtmLink(it.optString("browseId"), it.optString("params")) }
            ?.takeIf { it.browseId.isNotBlank() }
        return YtmShelf(title, strapline, items, rows, buttons = buttons, more = more)
    }

    private fun button(entry: JSONObject): YtmButton? {
        val b = entry.optJSONObject("musicNavigationButtonRenderer") ?: return null
        val browse = b.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint") ?: return null
        val id = browse.optString("browseId")
        val title = text(b.optJSONObject("buttonText"))
        if (id.isBlank() || title.isBlank()) return null
        val icon = b.optJSONObject("iconStyle")?.optJSONObject("icon")?.optString("iconType").orEmpty()
        val stripe = b.optJSONObject("solid")?.optLong("leftStripeColor") ?: 0L
        return YtmButton(title, id, browse.optString("params"), icon, stripe)
    }

    private fun item(entry: JSONObject): YtmItem? {
        entry.optJSONObject("musicTwoRowItemRenderer")?.let { r ->
            val wide = r.optString("aspectRatio").contains("16_9")
            return fromEndpoint(r.optJSONObject("navigationEndpoint"), text(r.optJSONObject("title")), text(r.optJSONObject("subtitle")), thumbnail(r), wide)
        }
        entry.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
            val columns = r.optJSONArray("flexColumns").objects().map {
                it.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
            }
            val title = text(columns.getOrNull(0))
            val subtitle = columns.drop(1).map { text(it) }.filter { it.isNotBlank() }.joinToString(" • ")
            val firstRun = columns.getOrNull(0)?.optJSONArray("runs")?.optJSONObject(0)
            val endpoint = firstRun?.optJSONObject("navigationEndpoint") ?: r.optJSONObject("navigationEndpoint")
            val videoId = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            val rank = text(r.optJSONObject("customIndexColumn")?.optJSONObject("musicCustomIndexColumnRenderer")?.optJSONObject("text"))
            val parsed = fromEndpoint(endpoint, title, subtitle, thumbnail(r), wide = false)
            return when {
                parsed != null -> parsed.copy(rank = rank)
                videoId.isNotBlank() -> YtmItem(YtmKind.SONG, title, subtitle, thumbnail(r), videoId = videoId, rank = rank)
                else -> null
            }
        }
        entry.optJSONObject("musicMultiRowListItemRenderer")?.let { r ->
            val watch = r.optJSONObject("onTap")?.optJSONObject("watchEndpoint") ?: return null
            val videoId = watch.optString("videoId")
            if (videoId.isBlank()) return null
            val subtitle = listOf(text(r.optJSONObject("secondTitle")), text(r.optJSONObject("subtitle"))).filter { it.isNotBlank() }.joinToString(" • ")
            return YtmItem(YtmKind.EPISODE, text(r.optJSONObject("title")), subtitle, thumbnail(r), videoId = videoId, playlistId = watch.optString("playlistId"))
        }
        return null
    }

    private fun fromEndpoint(endpoint: JSONObject?, title: String, subtitle: String, thumb: String, wide: Boolean): YtmItem? {
        if (endpoint == null || title.isBlank()) return null
        endpoint.optJSONObject("watchEndpoint")?.let { w ->
            val videoId = w.optString("videoId")
            if (videoId.isBlank()) return null
            val kind = if (wide) YtmKind.VIDEO else YtmKind.SONG
            return YtmItem(kind, title, subtitle, thumb, videoId = videoId, playlistId = w.optString("playlistId"), wide = wide)
        }
        endpoint.optJSONObject("watchPlaylistEndpoint")?.let { w ->
            val list = w.optString("playlistId")
            if (list.isBlank()) return null
            return YtmItem(YtmKind.PLAYLIST, title, subtitle, thumb, playlistId = list, wide = wide)
        }
        endpoint.optJSONObject("browseEndpoint")?.let { b ->
            val id = b.optString("browseId")
            if (id.isBlank()) return null
            val pageType = b.optJSONObject("browseEndpointContextSupportedConfigs")
                ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()
            val kind = when {
                pageType.endsWith("_ALBUM") || pageType.endsWith("_AUDIOBOOK") -> YtmKind.ALBUM
                pageType.endsWith("_PLAYLIST") -> YtmKind.PLAYLIST
                pageType.endsWith("_ARTIST") || pageType.endsWith("_USER_CHANNEL") -> YtmKind.ARTIST
                pageType.contains("PODCAST") -> YtmKind.PODCAST
                else -> YtmKind.OTHER
            }
            return YtmItem(kind, title, subtitle, thumb, browseId = id, wide = wide)
        }
        return null
    }

    /** The largest picture of an item; small list pictures are asked for at tile size. */
    private fun thumbnail(item: JSONObject): String {
        val holder = item.optJSONObject("thumbnailRenderer") ?: item.optJSONObject("thumbnail") ?: return ""
        val thumbs = holder.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: holder.optJSONObject("croppedSquareThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: return ""
        val best = thumbs.objects().maxByOrNull { it.optInt("width") } ?: return ""
        val url = best.optString("url")
        return if (best.optInt("width") in 1 until 226) SIZE_SUFFIX.replace(url, "=w226-h226") else url
    }

    private val SIZE_SUFFIX = Regex("=w\\d+-h\\d+")

    private fun text(o: JSONObject?): String {
        if (o == null) return ""
        o.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        return o.optJSONArray("runs").objects().joinToString("") { it.optString("text") }
    }

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }

    // ---- kept on the phone (shown at once on the next start, refreshed in the background) -----

    /** The home's chips and first shelves as JSON (see [restore]). */
    fun save(state: YtmHomeState): String {
        val root = JSONObject().put("v", 1).put("at", state.loadedAt)
        root.put("chips", JSONArray().apply {
            state.chips.forEach { put(JSONObject().put("t", it.title).put("p", it.params)) }
        })
        root.put("shelves", JSONArray().apply {
            state.shelves.forEach { shelf ->
                put(JSONObject().put("t", shelf.title).put("s", shelf.strapline).put("r", shelf.rows).put("i", JSONArray().apply {
                    shelf.items.forEach { i ->
                        put(
                            JSONObject().put("k", i.kind.name).put("t", i.title).put("s", i.subtitle).put("u", i.thumbnailUrl)
                                .put("v", i.videoId).put("l", i.playlistId).put("b", i.browseId).put("w", i.wide)
                        )
                    }
                }))
            }
        })
        return root.toString()
    }

    /** What [save] wrote; null if unreadable. [YtmHomeState.loadedAt] is 0 (to be refreshed). */
    fun restore(text: String): YtmHomeState? = try {
        val root = JSONObject(text)
        val chips = root.optJSONArray("chips").objects().map { YtmChip(it.optString("t"), it.optString("p"), false) }
            .filter { it.title.isNotBlank() }
        val shelves = root.optJSONArray("shelves").objects().mapNotNull { o ->
            val items = o.optJSONArray("i").objects().mapNotNull { i ->
                val kind = try { YtmKind.valueOf(i.optString("k")) } catch (_: Exception) { YtmKind.OTHER }
                YtmItem(kind, i.optString("t"), i.optString("s"), i.optString("u"), i.optString("v"), i.optString("l"), i.optString("b"), i.optBoolean("w"))
                    .takeIf { it.title.isNotBlank() }
            }
            if (items.isEmpty()) null else YtmShelf(o.optString("t"), o.optString("s"), items, o.optBoolean("r"))
        }
        if (shelves.isEmpty()) null else YtmHomeState(chips = chips, shelves = shelves)
    } catch (_: Exception) {
        null
    }

    /** The page in YouTube Music that an item opens (in the player page). */
    fun urlFor(item: YtmItem, base: String): String = when {
        item.videoId.isNotBlank() && item.playlistId.isNotBlank() -> "$base/watch?v=${item.videoId}&list=${item.playlistId}"
        item.videoId.isNotBlank() -> "$base/watch?v=${item.videoId}"
        item.kind == YtmKind.PLAYLIST && item.browseId.startsWith("VL") -> "$base/playlist?list=${item.browseId.removePrefix("VL")}"
        item.kind == YtmKind.PLAYLIST && item.playlistId.isNotBlank() -> "$base/playlist?list=${item.playlistId}"
        item.kind == YtmKind.ARTIST && item.browseId.startsWith("UC") -> "$base/channel/${item.browseId}"
        item.browseId.isNotBlank() -> "$base/browse/${item.browseId}"
        else -> base
    }
}

/** The music home's lower part: YouTube Music's own shelves (see [YouTubeMusicHome]). */
data class YtmHomeState(
    /** The home's mood chips (from the unfiltered home). */
    val chips: List<YtmChip> = emptyList(),
    /** The selected chip's params; "" = the whole home. */
    val selected: String = "",
    val shelves: List<YtmShelf> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String = "",
    val loadedAt: Long = 0L
)
