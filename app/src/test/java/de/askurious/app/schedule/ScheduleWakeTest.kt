package de.askurious.app.schedule

import de.askurious.app.data.Module
import de.askurious.app.data.Study
import de.askurious.app.data.Trigger
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * A study that goes on past the eight days the plan looks at wakes the phone within a week (security check
 * 2026-12-13): without a sync or the app opened in between, no alarm was set and the later prompts never came.
 */
class ScheduleWakeTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-10-24T07:00:00Z")

    private fun study(from: Int, last: LocalDate?, open: Boolean = false) = Study(
        code = "abc", secret = "s", title = "T", status = "active",
        firstDay = LocalDate.of(2026, 10, 24), lastDay = last, openEnd = open,
        modules = listOf(Module("m1", "m1", Trigger.Fixed(listOf(LocalTime.parse("09:00")), (1..7).toSet()), expires = 60,
            dayFrom = from, dayTo = Int.MAX_VALUE, notify = "")),
    )

    @Test
    fun aGapLongerThanTheHorizonStillSetsAnAlarm() {
        val week = now.toEpochMilli() + 7L * 24 * 3600 * 1000
        assertEquals(week, Schedule.nextMoment(listOf(study(20, LocalDate.of(2026, 12, 31))), now, berlin))
        assertEquals(week, Schedule.nextMoment(listOf(study(20, null, open = true)), now, berlin))
    }

    @Test
    fun aPromptWithinTheHorizonComesFirstAndAnEndedStudyWakesNothing() {
        // 09:00 in Berlin on 25 October 2026, the first day of winter time
        assertEquals(Instant.parse("2026-10-25T08:00:00Z").toEpochMilli(),
            Schedule.nextMoment(listOf(study(2, LocalDate.of(2026, 12, 31))), now, berlin))
        assertEquals(null, Schedule.nextMoment(listOf(study(20, LocalDate.of(2026, 10, 26))), now, berlin))
    }
}
