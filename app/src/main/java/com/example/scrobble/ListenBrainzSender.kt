package com.example.scrobble

import kotlinx.coroutines.delay

/**
 * Sends the waiting listens ([ScrobbleQueue]), oldest first, in batches of at most [BATCH], one
 * call at a time and at least [GAP_MS] apart (ListenBrainz asks for no more than one call a
 * second, and says when its window is used up). What each answer does:
 * - sent: those listens leave the queue;
 * - 400 (refused as they are): a single listen is dropped; a batch is sent again one by one, so
 *   only the refused ones are dropped (a clock that was wrong, a title ListenBrainz will not take);
 * - 401: stops, the queue is kept ([Outcome.SIGNED_OUT]: Settings says "ListenBrainz signed you out");
 * - 429, a server error, no connection: stops and keeps the queue ([Outcome.RETRY], WorkManager's
 *   backoff), unless ListenBrainz asked to wait [SHORT_RETRY_MS] or less (waited here, a few times).
 *
 * [stillAllowed] is asked right before every call (ListenBrainz still on, the same token, not
 * signed out): turned off or signed out during a long run, nothing more goes out
 * ([Outcome.STOPPED]) and what was not sent stays in the queue.
 */
class ListenBrainzSender(
    private val queue: ScrobbleQueue,
    private val submit: (ListenType, List<Listen>) -> ListenBrainzClient.Submit,
    private val stillAllowed: suspend () -> Boolean = { true },
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    enum class Outcome { DONE, RETRY, SIGNED_OUT, STOPPED }

    private var calls = 0
    private var waitMs = 0L

    suspend fun sendAll(): Outcome {
        var shortRetries = 0
        while (calls < MAX_CALLS) {
            val batch = queue.peek(BATCH)
            if (batch.isEmpty()) return Outcome.DONE
            when (val result = call(batch) ?: return Outcome.STOPPED) {
                is ListenBrainzClient.Submit.Sent -> {
                    queue.remove(batch)
                    shortRetries = 0
                }
                ListenBrainzClient.Submit.Rejected -> {
                    if (batch.size == 1) {
                        queue.remove(batch)
                    } else {
                        for (listen in batch) {
                            when (call(listOf(listen)) ?: return Outcome.STOPPED) {
                                is ListenBrainzClient.Submit.Sent, ListenBrainzClient.Submit.Rejected -> queue.remove(listOf(listen))
                                ListenBrainzClient.Submit.SignedOut -> return Outcome.SIGNED_OUT
                                is ListenBrainzClient.Submit.Retry -> return Outcome.RETRY
                            }
                        }
                    }
                }
                ListenBrainzClient.Submit.SignedOut -> return Outcome.SIGNED_OUT
                is ListenBrainzClient.Submit.Retry -> {
                    if (result.afterMs in 0..SHORT_RETRY_MS && shortRetries < SHORT_RETRIES) {
                        shortRetries++
                        waitMs = result.afterMs
                    } else {
                        return Outcome.RETRY
                    }
                }
            }
        }
        return Outcome.DONE
    }

    /**
     * One call, [GAP_MS] (or what ListenBrainz asked) after the one before; null, without a call,
     * when sending is no longer allowed.
     */
    private suspend fun call(listens: List<Listen>): ListenBrainzClient.Submit? {
        if (calls > 0) sleep(maxOf(GAP_MS, waitMs))
        if (!stillAllowed()) return null
        waitMs = 0L
        calls++
        val result = submit(ScrobbleRule.typeFor(listens.size), listens)
        if (result is ListenBrainzClient.Submit.Sent) waitMs = result.waitMs
        return result
    }

    companion object {
        const val BATCH = 50
        const val GAP_MS = 1_100L
        /** ListenBrainz asked to wait this long or less: waited for here rather than in 5 minutes. */
        const val SHORT_RETRY_MS = 60_000L
        const val SHORT_RETRIES = 3
        /** Calls in one run at most (a queue full of refused listens cannot keep it going). */
        const val MAX_CALLS = 300
    }
}
