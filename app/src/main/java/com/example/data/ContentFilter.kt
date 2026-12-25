package com.example.data

import com.example.recommend.ChipVideo
import com.example.recommend.ForYouVideo
import com.example.recommend.MusicSong
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/**
 * A channel blocked with "Block channel" (the owner's choice, December 2026). [id] is the
 * channel id (UC…) when known, [name] as YouTube shows it, [handle] ("@name") when known, [at]
 * when it was blocked.
 */
data class BlockedChannel(
    val id: String,
    val name: String,
    val handle: String = "",
    val at: Long = 0L
) {
    /** Identifies the entry (Unblock): the id, else the handle, else the name as matched. */
    val key: String get() = id.ifBlank { ContentFilter.normalizeHandle(handle).ifBlank { ContentFilter.normalize(name) } }
}

/**
 * Blocked channels and word filters (Settings → Filters, the owner's choice of December 2026):
 * videos from a blocked channel, and videos whose title has a filtered word or phrase, are
 * hidden wherever videos are listed: Home and all its chips, the Subscriptions feed, the Music
 * tab's own picks, the Shorts tab's start, and YouTube's pages (search, channels, under videos,
 * the Shorts feed; shield.js section 18 matches the same way). A video opened directly (a link,
 * the library) still plays. The library (history, playlists, Watch later) is the person's own and
 * is not filtered.
 *
 * Matching (shield.js `blockedChannel` / `blockedTitle` must stay the same):
 * - a channel by its id; by its handle; by its name only when the video names no id or handle
 *   (two channels can share a name), or when the channel was blocked without an id or handle;
 * - a word or phrase case-insensitively in the title (both NFKC-normalized, lower case, curly
 *   quotes straightened, spaces collapsed), as a whole word: a letter or digit right before or
 *   after it means another word ("art" is not in "party"). Ends that are not letters or digits
 *   ("c++", "#ad", an emoji) need nothing around them, and words in scripts written without
 *   spaces (Chinese, Japanese, Korean, Thai, Lao, Khmer, Burmese) match inside longer text.
 */
class ContentFilter(channels: List<BlockedChannel>, words: List<String>) {
    val channels: List<BlockedChannel> = channels
    val words: List<String> = words

    private val ids = channels.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }.toHashSet()
    private val handles = channels.mapNotNull { normalizeHandle(it.handle).takeIf { h -> h.isNotEmpty() } }.toHashSet()
    private val names = channels.mapNotNull { normalize(it.name).takeIf { n -> n.isNotEmpty() } }.toHashSet()
    /** Channels blocked by name alone (no id, no handle): matched by name everywhere. */
    private val loneNames = channels.filter { it.id.isBlank() && normalizeHandle(it.handle).isEmpty() }
        .mapNotNull { normalize(it.name).takeIf { n -> n.isNotEmpty() } }.toHashSet()
    private val patterns = words.mapNotNull { WordPattern.of(it) }

    /** Nothing blocked or filtered: lists are shown as they are. */
    val isEmpty: Boolean get() = ids.isEmpty() && handles.isEmpty() && names.isEmpty() && patterns.isEmpty()

    /** Whether the channel ([channelId], [channelName], [handle], as far as known) is blocked. */
    fun blocksChannel(channelId: String, channelName: String, handle: String = ""): Boolean {
        if (channelId.isNotBlank() && channelId in ids) return true
        val h = normalizeHandle(handle)
        if (h.isNotEmpty() && h in handles) return true
        val n = normalize(channelName)
        if (n.isEmpty()) return false
        if (n in loneNames) return true
        return channelId.isBlank() && h.isEmpty() && n in names
    }

    /** Whether [title] has one of the filtered words or phrases. */
    fun blocksTitle(title: String): Boolean {
        if (patterns.isEmpty() || title.isBlank()) return false
        val t = normalize(title)
        return patterns.any { it.matches(t) }
    }

    fun blocks(channelId: String, channelName: String, title: String, handle: String = ""): Boolean =
        blocksChannel(channelId, channelName, handle) || blocksTitle(title)

    fun forYou(list: List<ForYouVideo>): List<ForYouVideo> =
        if (isEmpty) list else list.filterNot { blocks(it.channelId, it.channelName, it.title) }

    fun feed(list: List<FeedItemEntity>): List<FeedItemEntity> =
        if (isEmpty) list else list.filterNot { blocks(it.channelId, it.channelName, it.title) }

    fun chipVideos(list: List<ChipVideo>): List<ChipVideo> =
        if (isEmpty) list else list.filterNot { blocks(it.channelId, it.channelName, it.title) }

    fun watched(list: List<WatchedVideo>): List<WatchedVideo> =
        if (isEmpty) list else list.filterNot { blocks(it.channelId, it.channelName, it.title) }

    fun songs(list: List<MusicSong>): List<MusicSong> =
        if (isEmpty) list else list.filterNot { blocks(it.channelId, it.artist, it.title) }

    /** A whole-word (or, for scripts without spaces, inside-text) match of one normalized word or phrase. */
    private class WordPattern(val text: String, val needStart: Boolean, val needEnd: Boolean) {
        fun matches(title: String): Boolean {
            var from = 0
            while (from <= title.length - text.length) {
                val i = title.indexOf(text, from)
                if (i < 0) return false
                val end = i + text.length
                val startOk = !needStart || i == 0 || !isWordChar(title.codePointBefore(i))
                val endOk = !needEnd || end >= title.length || !isWordChar(title.codePointAt(end))
                if (startOk && endOk) return true
                from = i + 1
            }
            return false
        }

        companion object {
            fun of(word: String): WordPattern? {
                val t = normalize(word)
                if (t.isEmpty()) return null
                val first = t.codePointAt(0)
                val last = t.codePointBefore(t.length)
                return WordPattern(t, isWordChar(first) && !writtenWithoutSpaces(first), isWordChar(last) && !writtenWithoutSpaces(last))
            }
        }
    }

    companion object {
        val NONE = ContentFilter(emptyList(), emptyList())

        /** At most this many word filters, each at most [MAX_WORD_LENGTH] characters. */
        const val MAX_WORDS = 300
        const val MAX_WORD_LENGTH = 100
        /** At most this many blocked channels (they also go to both pages' config). */
        const val MAX_CHANNELS = 1000

        private val SPACES = Regex("[\\s\\p{Z}]+")

        /** Text as matched: NFKC (fancy letters and wide forms become plain), lower case, plain quotes, single spaces. */
        fun normalize(text: String): String {
            if (text.isEmpty()) return ""
            return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT)
                .replace('\u2018', '\'').replace('\u2019', '\'').replace('\u201B', '\'').replace('\u2032', '\'')
                .replace('\u201C', '"').replace('\u201D', '"').replace('\u2033', '"')
                .replace(SPACES, " ")
                .trim()
        }

        /** A handle as matched: "@name" in lower case, from "@Name", "name" or a "/@Name" address. */
        fun normalizeHandle(handle: String): String {
            var h = handle.trim()
            if (h.isEmpty()) return ""
            h = h.substringAfterLast('/')
            h = try { java.net.URLDecoder.decode(h, "UTF-8") } catch (e: Exception) { h }
            h = h.removePrefix("@").trim()
            if (h.isEmpty()) return ""
            return "@" + Normalizer.normalize(h, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        }

        /**
         * A word or phrase as stored: trimmed and with single spaces, or null when it is empty,
         * longer than [MAX_WORD_LENGTH] or nothing to match (only spaces or quotes).
         */
        fun cleanWord(input: String): String? {
            val w = input.replace(SPACES, " ").trim()
            if (w.isEmpty() || w.length > MAX_WORD_LENGTH) return null
            return w.takeIf { normalize(it).any { c -> c != '"' && c != '\'' && c != ' ' } }
        }

        /** Letters, digits and combining marks (an Indian script's vowel signs belong to the word). */
        fun isWordChar(cp: Int): Boolean {
            if (Character.isLetter(cp)) return true
            return when (Character.getType(cp).toByte()) {
                Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
                Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
                else -> false
            }
        }

        private val NO_SPACE_SCRIPTS = setOf(
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL, Character.UnicodeScript.THAI, Character.UnicodeScript.LAO,
            Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR
        )

        /**
         * Scripts written without spaces between words (and Korean, whose words carry their
         * endings): a word there is found inside longer text.
         */
        fun writtenWithoutSpaces(cp: Int): Boolean =
            try { Character.UnicodeScript.of(cp) in NO_SPACE_SCRIPTS } catch (e: IllegalArgumentException) { false }

        fun channelsToJson(channels: List<BlockedChannel>): String = JSONArray().apply {
            channels.forEach { c ->
                put(JSONObject().put("id", c.id).put("name", c.name).put("handle", c.handle).put("at", c.at))
            }
        }.toString()

        /** Blocked channels from their stored JSON (a backup or the preferences); bad entries are skipped. */
        fun channelsFromJson(json: String?): List<BlockedChannel> {
            if (json.isNullOrBlank()) return emptyList()
            return try { channelsFromArray(JSONArray(json)) } catch (e: Exception) { emptyList() }
        }

        fun channelsFromArray(array: JSONArray): List<BlockedChannel> {
            val out = LinkedHashMap<String, BlockedChannel>()
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("id").trim().takeIf { it.startsWith("UC") }.orEmpty()
                val c = BlockedChannel(id, o.optString("name").trim(), o.optString("handle").trim(), o.optLong("at"))
                if (c.key.isNotEmpty() && c.key !in out) out[c.key] = c
                if (out.size >= MAX_CHANNELS) break
            }
            return out.values.toList()
        }

        fun wordsToJson(words: List<String>): String = JSONArray(words).toString()

        /** Word filters from their stored JSON; cleaned, without duplicates (as matched). */
        fun wordsFromJson(json: String?): List<String> {
            if (json.isNullOrBlank()) return emptyList()
            return try { wordsFromArray(JSONArray(json)) } catch (e: Exception) { emptyList() }
        }

        fun wordsFromArray(array: JSONArray): List<String> {
            val out = LinkedHashMap<String, String>()
            for (i in 0 until array.length()) {
                val w = cleanWord(array.optString(i)) ?: continue
                out.putIfAbsent(normalize(w), w)
                if (out.size >= MAX_WORDS) break
            }
            return out.values.toList()
        }
    }
}
