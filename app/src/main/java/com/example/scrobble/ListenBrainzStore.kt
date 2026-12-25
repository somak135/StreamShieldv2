package com.example.scrobble

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's ListenBrainz token and account name, in a SharedPreferences file of their own
 * ([FILE]) that is left out of Android's backups and device transfers (res/xml backup rules) and
 * is not part of the app's own backup file: the token stays on this phone. It is never logged.
 * One per process ([ListenBrainz.get]), so the sender's "signed out" reaches Settings.
 */
class ListenBrainzStore(context: Context) {
    /** What Settings shows: a token is saved, for which account, and whether ListenBrainz refused it since. */
    data class Account(val hasToken: Boolean = false, val userName: String = "", val signedOut: Boolean = false)

    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _account = MutableStateFlow(read())
    val account: StateFlow<Account> = _account.asStateFlow()

    val token: String get() = prefs.getString(KEY_TOKEN, "").orEmpty()

    /** A token ListenBrainz accepted, for [userName]. */
    @Synchronized
    fun save(token: String, userName: String) {
        prefs.edit().putString(KEY_TOKEN, token.trim()).putString(KEY_USER, userName).putBoolean(KEY_SIGNED_OUT, false).apply()
        _account.value = read()
    }

    /** ListenBrainz answered 401: nothing more is sent until a token is checked again. */
    @Synchronized
    fun markSignedOut() {
        if (token.isBlank()) return
        prefs.edit().putBoolean(KEY_SIGNED_OUT, true).apply()
        _account.value = read()
    }

    /** "Remove token". */
    @Synchronized
    fun remove() {
        prefs.edit().clear().apply()
        _account.value = Account()
    }

    private fun read(): Account {
        val token = prefs.getString(KEY_TOKEN, "").orEmpty()
        return if (token.isBlank()) Account()
        else Account(true, prefs.getString(KEY_USER, "").orEmpty(), prefs.getBoolean(KEY_SIGNED_OUT, false))
    }

    companion object {
        /** Excluded in res/xml/backup_rules.xml and data_extraction_rules.xml: keep in step. */
        const val FILE = "listenbrainz"
        private const val KEY_TOKEN = "token"
        private const val KEY_USER = "user_name"
        private const val KEY_SIGNED_OUT = "signed_out"
    }
}
