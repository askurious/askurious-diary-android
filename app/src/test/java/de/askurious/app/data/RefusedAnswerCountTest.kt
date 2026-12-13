package de.askurious.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An answer the server refused for good no longer counts as given (security check 2026-12-13): not for today's
 * maximum of own reports and not as an opened prompt. One refused only for now, or held back by the clock, still does.
 */
class RefusedAnswerCountTest {
    private fun item(refusal: String?, since: Long? = null) = AnswerQueue.Item(
        id = "a", study = "s", module = "m", due = null, notified = null, started = 1, completed = 2, version = "v",
        form = "{}", refusedSince = since, refusal = refusal,
    )

    @Test
    fun onlyAnswersTheServerMayStillTakeCount() {
        assertTrue(item(null).counts)
        assertTrue(item("paused", since = 5).counts)
        assertTrue(item("unauthorised", since = 5).counts)
        assertTrue(item("clock").counts)
        assertFalse(item("changed").counts)
        assertFalse(item("daily_limit", since = 5).counts)
        assertFalse(item("expired").counts)
        assertFalse(item("unconfirmed").counts)
    }
}
