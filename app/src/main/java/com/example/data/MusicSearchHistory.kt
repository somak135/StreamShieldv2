package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * The Music tab's own recent searches, kept apart from Home's (YouTube's) as the YouTube Music
 * app keeps its search history apart from YouTube's. The newest [KEEP] searches made on this
 * phone, newest first, one per query whatever its case (the latest wording is kept). A small
 * SharedPreferences file of its own ([FILE]): not synced, not in the app's backup file (Android's
 * own backup takes it as it takes Home's searches in the library database).
 *
 * Every method reads or writes the file: call them off the main thread. The list is read on
 * first use, so a search recorded before [load] ran is not lost.
 */
class MusicSearchHistory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private var loaded = false
    private val _recent = MutableStateFlow<List<String>>(emptyList())

    /** Newest first; empty until [load] (or any other call) has read the file. */
    val recent: StateFlow<List<String>> = _recent.asStateFlow()

    /** Reads the saved list (IO thread). */
    @Synchronized
    fun load() {
        current()
    }

    /** A music search was made: [query] goes to the top. Returns false when nothing changed. */
    @Synchronized
    fun record(query: String): Boolean = save(added(current(), query))

    /** One search removed (the ✕ beside it). */
    @Synchronized
    fun remove(query: String): Boolean = save(removed(current(), query))

    /** All of them removed ("Clear search history"). */
    @Synchronized
    fun clear() {
        loaded = true
        _recent.value = emptyList()
        prefs.edit().remove(KEY).apply()
    }

    private fun current(): List<String> {
        if (!loaded) {
            _recent.value = decode(prefs.getString(KEY, null))
            loaded = true
        }
        return _recent.value
    }

    private fun save(list: List<String>): Boolean {
        if (list == _recent.value) return false
        _recent.value = list
        prefs.edit().putString(KEY, encode(list)).apply()
        return true
    }

    companion object {
        const val FILE = "music_searches"
        private const val KEY = "recent"

        /** Searches kept; the search screen shows the newest [com.example.ui.components.RECENT_SHOWN]. */
        const val KEEP = 30

        /** As Home's (LibraryRepository.recordSearch). */
        const val MAX_LENGTH = 120

        /** [list] with [query] (trimmed, at most [MAX_LENGTH]) at the top, its other spellings gone, [KEEP] at most. */
        fun added(list: List<String>, query: String): List<String> {
            val q = query.trim().take(MAX_LENGTH).trim()
            if (q.isEmpty()) return list
            return (listOf(q) + list.filterNot { it.equals(q, ignoreCase = true) }).take(KEEP)
        }

        /** [list] without [query] in any case. */
        fun removed(list: List<String>, query: String): List<String> {
            val q = query.trim()
            return list.filterNot { it.equals(q, ignoreCase = true) }
        }

        fun encode(list: List<String>): String = JSONArray(list).toString()

        /** The saved list; anything unreadable counts as empty, odd entries are dropped. */
        fun decode(json: String?): List<String> {
            if (json.isNullOrBlank()) return emptyList()
            val array = try {
                JSONArray(json)
            } catch (_: Exception) {
                return emptyList()
            }
            var list = emptyList<String>()
            // Oldest first, so a duplicate keeps its newest place.
            for (i in array.length() - 1 downTo 0) {
                val q = array.opt(i) as? String ?: continue
                list = added(list, q)
            }
            return list
        }
    }
}
