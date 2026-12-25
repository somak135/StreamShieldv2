package com.example.imports

/**
 * Takeout's watch-history.json names each video in the account's language: "Watched <title>" in
 * English, other words (before, after or around the title) in other languages. Every English tool
 * removes "Watched "; with any other language the whole phrase became the title. The words are
 * learned from the file itself instead ([learn]): what nearly every title starts and ends with.
 *
 * - Only titles of real video rows are used (ads, posts and removed videos are left out first).
 * - A prefix or suffix counts when at least [SHARE] of the titles have it and there are at least
 *   [MIN_TITLES] of them, cut at a word boundary (languages without spaces: at most [MAX_AFFIX]
 *   characters), so one odd row cannot cancel it and a title's own first word is not taken.
 * - Titles the library already knows vote for the words around them ([learn]'s `known`), which
 *   also works for a small file.
 * - English "Watched " is known; it wins when most titles start with it.
 * - YouTube titles are at most 100 characters: a cleaned title longer than that still has the
 *   words in it and is stored blank (filled in later from the video page) rather than wrong.
 */
object TitleCleaner {
    const val SHARE = 0.9
    const val MIN_TITLES = 20
    const val MAX_AFFIX = 40
    /** YouTube's limit for a title, in characters. */
    const val MAX_TITLE = 100
    /** Titles looked at when learning; evenly spread over the file. */
    private const val SAMPLE = 5000
    private const val ENGLISH = "Watched "

    data class Affix(val prefix: String, val suffix: String) {
        /** [raw] without the words; blank when what is left cannot be a title. */
        fun clean(raw: String): String {
            var t = raw
            if (prefix.isNotEmpty() && t.startsWith(prefix)) t = t.substring(prefix.length)
            if (suffix.isNotEmpty() && t.endsWith(suffix)) t = t.substring(0, t.length - suffix.length)
            t = t.trim()
            return if (t.codePointCount(0, t.length) > MAX_TITLE) "" else t
        }

        companion object {
            val NONE = Affix("", "")
        }
    }

    /**
     * The words around [titles] (raw Takeout titles of real video rows). [known] pairs a raw title
     * with the title the library already has for the same video.
     */
    fun learn(titles: List<String>, known: List<Pair<String, String>> = emptyList()): Affix {
        val sample = if (titles.size <= SAMPLE) titles else List(SAMPLE) { titles[(it.toLong() * titles.size / SAMPLE).toInt()] }
        // English first: its word is known, and a file whose titles all start alike ("Watched
        // How to ...") would otherwise lose the shared words too.
        if (sample.isNotEmpty() && sample.count { it.startsWith(ENGLISH) } >= sample.size * SHARE) return Affix(ENGLISH, "")
        if (sample.size >= MIN_TITLES) {
            val prefix = commonAffix(sample, fromStart = true)
            val suffix = commonAffix(sample, fromStart = false)
            if (prefix.isNotEmpty() || suffix.isNotEmpty()) return Affix(prefix, suffix)
        }
        vote(known)?.let { return it }
        // A small English file with a few odd rows.
        if (sample.isNotEmpty() && sample.count { it.startsWith(ENGLISH) } * 2 > sample.size) return Affix(ENGLISH, "")
        return Affix.NONE
    }

    /** The words most known titles were found between (at least two votes, or every vote when there is one). */
    private fun vote(known: List<Pair<String, String>>): Affix? {
        val votes = known.mapNotNull { (raw, title) ->
            val t = title.trim()
            if (t.isEmpty() || t == raw) return@mapNotNull null
            val i = raw.indexOf(t)
            if (i < 0) null else Affix(raw.substring(0, i), raw.substring(i + t.length))
        }
        if (votes.isEmpty()) return null
        val (best, n) = votes.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        if (best == Affix.NONE) return null
        return if (n >= 2 || votes.size == 1) best else null
    }

    /**
     * The longest prefix (or suffix) that at least [SHARE] of [titles] share, cut back to a word
     * boundary: the shared part must end (start) with white space, so a title's own first letters
     * are not taken. Without any space it is kept only up to [MAX_AFFIX] characters.
     */
    private fun commonAffix(titles: List<String>, fromStart: Boolean): String {
        val need = (titles.size * SHARE).let { kotlin.math.ceil(it).toInt() }
        var best = ""
        for (k in 1..MAX_AFFIX) {
            val counts = HashMap<String, Int>()
            for (t in titles) {
                if (t.length <= k) continue
                val part = if (fromStart) t.substring(0, k) else t.substring(t.length - k)
                counts[part] = (counts[part] ?: 0) + 1
            }
            val top = counts.maxByOrNull { it.value } ?: break
            if (top.value < need) break
            best = top.key
        }
        if (best.isEmpty()) return ""
        if (fromStart) {
            val cut = best.lastIndexOf(' ')
            return when {
                cut >= 0 -> best.substring(0, cut + 1)
                best.any { it.isWhitespace() } -> ""
                // No space at all: a language written without them (or a single long word).
                else -> if (isSpaceless(best)) best else ""
            }
        } else {
            val cut = best.indexOf(' ')
            return when {
                cut >= 0 -> best.substring(cut)
                else -> if (isSpaceless(best)) best else ""
            }
        }
    }

    /** Characters of scripts written without spaces between words (CJK, Thai ...). */
    private fun isSpaceless(text: String): Boolean = text.any { ch ->
        val block = Character.UnicodeBlock.of(ch)
        block == Character.UnicodeBlock.HIRAGANA || block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.THAI || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
    }
}
