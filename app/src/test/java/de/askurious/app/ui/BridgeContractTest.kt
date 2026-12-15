package de.askurious.app.ui

import android.webkit.JavascriptInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bridge participant.js talks to (server: app/static/participant.js): window.AskuriousApp.done() when an entry
 * ended and window.AskuriousApp.offlineSubmit(json) for a kept page. The server's tests/test_diary_app_bridge.py runs
 * the real pages against these names in a browser; this test checks that the app offers them, so that a rename on
 * either side fails a test instead of losing answers without an error.
 */
class BridgeContractTest {
    @Test
    fun theBridgeHasTheNameAndTheFunctionsParticipantJsCalls() {
        assertEquals("AskuriousApp", EntryActivity.BRIDGE)
        val bridge = EntryActivity.Bridge::class.java
        for ((name, params) in listOf("done" to arrayOf<Class<*>>(), "offlineSubmit" to arrayOf<Class<*>>(String::class.java))) {
            val method = bridge.getDeclaredMethod(name, *params)
            // without the annotation the WebView does not offer the function to the page
            assertNotNull(name, method.getAnnotation(JavascriptInterface::class.java))
        }
    }

    /**
     * Audit 2026-10-13, AN-12: on the server's online pages the bridge is a message channel of the main frame; the
     * script the app puts at the start of each page offers participant.js the same names, and nothing to a frame.
     */
    @Test
    fun theBridgeScriptOffersTheSameNamesOnlyToTheMainFrame() {
        val script = EntryActivity.BRIDGE_SCRIPT
        assertTrue(script.contains("window.AskuriousApp = {"))
        assertTrue(script.contains("done: function ()"))
        assertTrue(script.contains("offlineSubmit: function (json)"))
        assertTrue(script.contains("window.top !== window"))
        assertTrue(script.contains("postMessage(\"done\")"))
        assertTrue(script.contains("postMessage(\"offline:\" + String(json))"))
        assertFalse(script.contains("$"))
    }

    /**
     * UI/UX audit 2026-10-17, A12: the back gesture presses the page's own "Back" of participant/_nav.html (a submit
     * button of the page's form, class p-back, name "nav", value "back") and learns whether there was one.
     */
    @Test
    fun theBackGesturePressesTheBackButtonOfTheParticipantNavigation() {
        val script = EntryActivity.PAGE_BACK
        assertTrue(script.contains("form button.p-back[name=\"nav\"][value=\"back\"]"))
        assertTrue(script.contains("b.click()"))
        assertTrue(script.contains("return false"))
        assertTrue(script.contains("return true"))
        assertFalse(script.contains("history"))
        assertFalse(script.contains("$"))
    }

    /**
     * Audit 2026-10-18, AND-04: a draft the page handed over went back into the page as code (`const old = <draft>;`),
     * and org.json takes unquoted words such as alert(1). It now goes back only as a string literal for JSON.parse.
     */
    @Test
    fun aDraftGoesBackIntoThePageAsDataNotAsCode() {
        val literal = EntryActivity.draftLiteral("""{"page":alert(document.domain),"values":[]}""")
        assertTrue(literal, literal.startsWith("JSON.parse(\"") && literal.endsWith("\")"))
        // inside the string literal: every quote of the JSON text is escaped, so the page's own text ends nowhere
        val inner = literal.removePrefix("JSON.parse(\"").removeSuffix("\")")
        assertFalse(literal, Regex("(?<!\\\\)\"").containsMatchIn(inner))
        assertFalse(literal, literal.contains(":alert("))
        assertEquals("null", EntryActivity.draftLiteral(null))
        assertEquals("null", EntryActivity.draftLiteral("alert(1)"))
        assertEquals("null", EntryActivity.draftLiteral("[1]"))
    }

    /**
     * Audit 2026-10-18, AND-01: the kept page's WebView answered every request it did not know with 404, also the
     * document loadDataWithBaseURL puts in (a data: address): the participant saw the WebView's error page. That
     * document now loads as it is; anything that could reach the network still does not.
     */
    @Test
    fun theKeptPageItselfLoadsWithoutTheNetwork() {
        assertTrue(EntryActivity.offlinePassThrough("data"))
        assertTrue(EntryActivity.offlinePassThrough("DATA"))
        assertTrue(EntryActivity.offlinePassThrough("about"))
        assertFalse(EntryActivity.offlinePassThrough("https"))
        assertFalse(EntryActivity.offlinePassThrough("http"))
        assertFalse(EntryActivity.offlinePassThrough(null))
        // a kept file is taken as the type it names and tells no other site; one under /media/ that can hold script
        // runs none (security audit 2026-11-26, SEC-07, SEC-10)
        val script = EntryActivity.keptHeaders("/static/participant.js", "text/javascript")
        assertEquals("nosniff", script["X-Content-Type-Options"])
        assertEquals("no-referrer", script["Referrer-Policy"])
        assertNull(script["Content-Security-Policy"])
        assertTrue(EntryActivity.keptHeaders("/media/1/logo.svg", "image/svg+xml").getValue("Content-Security-Policy").contains("default-src 'none'"))
        assertNull(EntryActivity.keptHeaders("/media/1/bild.png", "image/png")["Content-Security-Policy"])
    }

    /**
     * The kept page comes from the app with a policy (as in the iOS app): nothing it runs may connect, frame, send a
     * form or change its base address; its own scripts, styles, pictures and fonts still load.
     */
    @Test
    fun theKeptPageComesWithAPolicyThatLetsNothingOut() {
        val policy = EntryActivity.keptPageHeaders().getValue("Content-Security-Policy")
        assertEquals(EntryActivity.KEPT_PAGE_POLICY, policy)
        for (d in listOf("default-src 'self'", "script-src 'self' 'unsafe-inline'", "connect-src 'none'", "frame-src 'none'",
            "child-src 'none'", "object-src 'none'", "form-action 'none'", "base-uri 'none'", "img-src 'self' data: blob:")) {
            assertTrue(d, policy.split(";").map { it.trim() }.contains(d))
        }
        assertEquals("nosniff", EntryActivity.keptPageHeaders()["X-Content-Type-Options"])
    }

    /** Links of a page open outside only as https, mail or phone links; plain http no more. */
    @Test
    fun onlyHttpsMailAndPhoneLinksOpenOutside() {
        assertEquals(setOf("https", "mailto", "tel"), EntryActivity.OUTSIDE_SCHEMES)
    }

    /** Closing a study: its own entry tasks, which may still be listed for a moment, do not keep the web data. */
    @Test
    fun theTasksOfTheStudyJustClosedDoNotCountAsOpen() {
        assertTrue(EntryActivity.countsAsClosed("abc", "abc"))
        assertFalse(EntryActivity.countsAsClosed("other", "abc"))
        assertFalse(EntryActivity.countsAsClosed("abc", null))
        assertFalse(EntryActivity.countsAsClosed(null, null))
    }
}
