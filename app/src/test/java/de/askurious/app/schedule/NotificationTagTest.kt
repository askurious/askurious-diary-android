package de.askurious.app.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The tag of a study's notifications is keyed with a random key of the phone: it does not show the study's code. */
class NotificationTagTest {
    @Test
    fun theTagDependsOnTheKeyOfThePhone() {
        val one = ByteArray(32) { 1 }
        val two = ByteArray(32) { 2 }
        assertEquals(Alarms.tagOf("k7qm2x", one), Alarms.tagOf("k7qm2x", one))
        assertNotEquals(Alarms.tagOf("k7qm2x", one), Alarms.tagOf("k7qm2x", two))
        assertNotEquals(Alarms.tagOf("k7qm2x", one), Alarms.tagOf("k7qm2y", one))
        // not the digest of earlier versions, which anyone could compute from the code
        assertNotEquals(Alarms.tagOf("k7qm2x"), Alarms.tagOf("k7qm2x", one))
    }
}
