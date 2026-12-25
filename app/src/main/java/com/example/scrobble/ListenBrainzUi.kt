package com.example.scrobble

/**
 * Settings → ListenBrainz: the saved account, how many listens wait to be sent, and the last
 * token check's message ([status]; "" when there is none to show).
 */
data class ListenBrainzUi(
    val account: ListenBrainzStore.Account = ListenBrainzStore.Account(),
    val waiting: Int = 0,
    val status: String = ""
) {
    /** The line under the token field: a check under way or its problem, else the account's state. */
    val statusLine: String
        get() = when {
            status.isNotEmpty() -> status
            account.signedOut -> SIGNED_OUT
            account.hasToken && account.userName.isNotBlank() -> "Signed in as ${account.userName}"
            account.hasToken -> "Token saved"
            else -> ""
        }

    /** "3 listens waiting to send" (none: ""). */
    val waitingLine: String
        get() = when (waiting) {
            0 -> ""
            1 -> "1 listen waiting to send"
            else -> "$waiting listens waiting to send"
        }

    companion object {
        const val CHECKING = "Checking…"
        const val UNKNOWN_TOKEN = "ListenBrainz doesn't know this token"
        const val UNREACHABLE = "Couldn't reach ListenBrainz. Try again."
        const val SIGNED_OUT = "ListenBrainz signed you out. Check your token again or paste a new one."
    }
}
