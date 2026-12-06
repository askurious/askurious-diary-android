package de.askurious.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * When a module is due: at fixed times on some weekdays, at random times within time windows, or whenever the
 * participant wants to report. Fixed and random modules are prompted (notification, expiry, reminder).
 */
sealed class Trigger {
    /** [weekdays]: ISO numbers, 1 = Monday .. 7 = Sunday. */
    data class Fixed(val times: List<LocalTime>, val weekdays: Set<Int>) : Trigger()

    /**
     * [perDay] prompts a day at times drawn per person and day (RandomTimes) within [windows] ("HH:MM" start and
     * end, local time; an end before the start runs over midnight into the early morning of the same day), at
     * least [minGap] minutes apart, outside the participant's quiet hours.
     */
    data class Random(val perDay: Int, val windows: List<Pair<String, String>>, val minGap: Int, val weekdays: Set<Int>) : Trigger()
    data class Self(val label: String, val maxPerDay: Int) : Trigger()

    /** Whether the schedule gives prompts for this trigger (fixed or random). */
    val prompted: Boolean get() = this !is Self
}

/** Quiet hours from [start] to [end] ("HH:MM", local time; an end before the start runs over midnight). */
data class Quiet(val start: String, val end: String) {
    fun toJson(): JSONArray = JSONArray(listOf(start, end))

    companion object {
        private val TIME = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

        /**
         * Whether the quiet hours of the dialog can be saved: switched off ([on] false), or from [start] to a
         * different [end]. The same time twice is no quiet time at all; the dialog says so instead of saving none.
         */
        fun draftValid(on: Boolean, start: String, end: String): Boolean = !on || start != end

        /** ["22:00", "07:00"] or null; anything else is no quiet hours. */
        fun fromJson(a: JSONArray?): Quiet? {
            if (a == null || a.length() != 2) return null
            val start = hhmm(a.optString(0)) ?: return null
            val end = hhmm(a.optString(1)) ?: return null
            return Quiet(start, end)
        }

        /** "7:05" or "07:05" as "07:05"; null when it is no time of day. */
        fun hhmm(text: String): String? {
            val m = TIME.matchEntire(text.trim()) ?: return null
            return "%02d:%s".format(java.util.Locale.ROOT, m.groupValues[1].toInt(), m.groupValues[2])
        }
    }
}

/** Quiet hours [quiet] (null: none) valid from day [from] on, until a later entry of the history. */
data class QuietFrom(val from: LocalDate, val quiet: Quiet?) {
    fun toJson(): JSONObject = JSONObject().put("from", from.toString()).put("q", quiet?.toJson() ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): QuietFrom? {
            val from = o.optStringOrNull("from")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
            return QuietFrom(from, if (o.isNull("q")) null else Quiet.fromJson(o.optJSONArray("q")))
        }

        /**
         * The quiet hours valid on [day]: those of the last entry from [day] or earlier (the history is in order);
         * the server's diary.quiet_on.
         */
        fun on(history: List<QuietFrom>, day: LocalDate): Quiet? = history.lastOrNull { !it.from.isAfter(day) }?.quiet

        /**
         * [history] with a change to [quiet] valid from [from], by the server's rule (diary.set_quiet): no entry when
         * the last one has the same quiet hours, and an entry of the same day is replaced.
         */
        fun with(history: List<QuietFrom>, from: LocalDate, quiet: Quiet?): List<QuietFrom> {
            if (history.lastOrNull()?.quiet == quiet) return history
            return history.filterNot { it.from == from } + QuietFrom(from, quiet)
        }
    }
}

/** A repeatable part of a diary study (server: Survey.sampling["modules"]). */
data class Module(
    val key: String,
    val name: String,
    val trigger: Trigger,
    /** minutes until a prompt expires; 0 = never */
    val expires: Int,
    /** active from day [dayFrom] to day [dayTo] of the study period (1-based, both included) */
    val dayFrom: Int,
    val dayTo: Int,
    /** the text of the notification; blank = the default text */
    val notify: String,
    /** minutes after the prompt for a second notification if it was not opened; 0 = none (prompted modules only) */
    val reminder: Int = 0,
    /** the module can be answered without a connection: the app keeps its page (OfflinePages) */
    val offline: Boolean = false,
    /**
     * A prompted (fixed or random) module the participant may also start themselves, when something happens (server:
     * "self" of the module); null for none. A [Trigger.Self] module has its own trigger for that.
     */
    val selfStart: Trigger.Self? = null,
    /**
     * The self-started reports of this module the server counted on the study's day [Study.selfDate] (server:
     * "self_today"), as its daily limit counts them; the answers still waiting on the phone come on top.
     */
    val selfToday: Int = 0,
) {
    /** How the participant starts this module themselves, null when only the schedule asks it. */
    val selfTrigger: Trigger.Self? get() = trigger as? Trigger.Self ?: selfStart

    /** Whether the participant can start this module on study day [day] (1-based). */
    fun selfOn(day: Int): Boolean = selfTrigger != null && day >= dayFrom && day <= dayTo
}

/**
 * The exit questionnaire of a study (server: "exit" of POST /study). [open]: it can be answered now; the server sets
 * it after the person's study period ended (finished or ended) until [until], and only while it is not answered.
 */
data class Exit(val name: String, val open: Boolean, val until: LocalDate?) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("open", open).put("until", until?.toString() ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject?): Exit? = o?.let {
            Exit(it.optString("name"), it.optBoolean("open", false), it.optStringOrNull("until")?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() })
        }
    }
}

data class ZoneFrom(val from: LocalDate?, val zone: ZoneId) {
    fun toJson(): JSONObject = JSONObject().put("from", from?.toString() ?: JSONObject.NULL).put("tz", zone.id)
    companion object {
        fun fromJson(o: JSONObject): ZoneFrom? = runCatching {
            ZoneFrom(o.optStringOrNull("from")?.let(LocalDate::parse), ZoneId.of(o.getString("tz")))
        }.getOrNull()
    }
}

/** One enrolment of this device in a diary study. [secret] is the only key to it; the server keeps its hash. */
data class Study(
    val code: String,
    val secret: String,
    val title: String,
    /**
     * pending (first questionnaire not done) | active | paused (by the researchers) | finished | left | ended (by the
     * researchers, also early for this person)
     */
    val status: String,
    val firstDay: LocalDate?,
    val lastDay: LocalDate?,
    val modules: List<Module>,
    /**
     * Epoch milliseconds of the first 401 in a row from the server (secret unknown), null while the server knows
     * the secret. Kept only on the device; see [unauthorised].
     */
    val unauthorisedSince: Long? = null,
    /** The participant left while the server could not be reached: the app tells it at the next sync. */
    val leavePending: Boolean = false,
    /** The person's seed of the random prompts (from the server, below 2^53); 0 until the first sync. */
    val seed: Long = 0L,
    /** The quiet hours as the server keeps them: each entry valid from its day on (ordered). */
    val quiet: List<QuietFrom> = emptyList(),
    /**
     * Quiet hours the participant set that the server has not confirmed yet (no connection); sent with the next
     * sync. Until then the app takes them as valid from [QuietFrom.from], the day after they were set.
     */
    val quietPending: QuietFrom? = null,
    /**
     * The pauses the researchers set for this person: from and to (local dates, both included; to null = still
     * paused). No prompt on these days, also after the person is active again.
     */
    val pauses: List<Pair<LocalDate, LocalDate?>> = emptyList(),
    /** The exit questionnaire, null when the study has none. */
    val exit: Exit? = null,
    /** The clock of a fast-forward test person, null for real time. */
    val clock: Clock? = null,
    /**
     * The server of the study ("https://ask.askurious.de"): the one its join link named, else [Api.defaultServer]. Kept
     * only on the device; every call for the study goes there.
     */
    val server: String = Api.defaultServer,
    /** The oldest app version (versionCode) the server still accepts for this study; 0 = every version. */
    val minAppVersion: Int = 0,
    /** The colours of the study's pages for the app's screens around them; null: the app's own look. */
    val look: Look? = null,
    /** A short sentence of the researchers about the study (server: "summary"); blank for none. */
    val summary: String = "",
    /** The study period has no last day: it runs until the researchers end it (server: "open_end"). */
    val openEnd: Boolean = false,
    /** The study's day the counts [Module.selfToday] belong to (server: "self_date"); null from an older server. */
    val selfDate: String? = null,
    /**
     * Whether the notifications of this study ring with the phone's notification sound. Chosen by the participant
     * and kept only on the device (the server never sends it; Sync.merged keeps it).
     */
    val sound: Boolean = true,
    /**
     * The participant allowed the pages of this study the microphone or the location (asked by the app at the first
     * question that needs it, taken back on the study's page). The phone's own permission counts for the whole app;
     * without this, a study got what the participant had allowed another one (security audit 2026-11-26, SEC-02).
     * Kept only on the device and read only from its own store: nothing a server sends sets them.
     */
    val allowMicrophone: Boolean = false,
    val allowLocation: Boolean = false,
    val timezone: String? = null,
    val zoneHistory: List<ZoneFrom> = emptyList(),
    val contact: String = "",
    val completedPrompts: Set<String> = emptySet(),
    /**
     * The moment (epoch milliseconds, study's time) from which the prompts of this person count (server:
     * "prompts_from"); null when the server leaves none out or does not send it (an older server). The server counts
     * no prompt due before the entry part was completed, and it never sends that moment itself: it sends the minute
     * after the last prompt it leaves out (audit 2026-10-18, follow-up of AND-02: joined late in the day, the app
     * offered the earlier prompts of the day and the server refused their answers with 400).
     */
    val promptsFrom: Long? = null,
) {
    val running get() = status == "active"

    /** Whether the server asks for a newer app than [versionCode] (the one running). */
    fun needsUpdate(versionCode: Int): Boolean = minAppVersion > versionCode

    /** The modules the participant can start themselves on study day [day]. */
    fun selfModules(day: Int): List<Module> = modules.filter { it.selfOn(day) }

    /** Whether the study has a module the participant can start themselves (on some day). */
    val hasSelf: Boolean get() = modules.any { it.selfTrigger != null }

    /** The study's time (epoch milliseconds) at the real moment [real]: virtual for a fast-forward person. */
    fun now(real: Long = System.currentTimeMillis()): Long = clock?.virtual(real) ?: real

    /** The study's time at the real [real] as an Instant. */
    fun at(real: Instant): Instant = if (clock == null) real else Instant.ofEpochMilli(clock.virtual(real.toEpochMilli()))

    /** The real moment at which the study's time reaches [time] (epoch milliseconds). */
    fun realAt(time: Long): Long = clock?.real(time) ?: time

    /** The study's date today, in [zone]. */
    /**
     * How many more reports of [m] the participant may start today: its daily maximum less the reports the server
     * counted today ([Module.selfToday], only while [selfDate] is today) and [waiting] answers not yet sent; null
     * without a maximum (UI/UX audit 2026-10-29, AND-05). The server keeps the last word.
     */
    fun selfLeft(m: Module, waiting: Int, real: Long = System.currentTimeMillis()): Int? {
        val max = m.selfTrigger?.maxPerDay?.takeIf { it > 0 } ?: return null
        val sent = if (selfDate != null && selfDate == today(real = real).toString()) m.selfToday else 0
        return (max - sent - waiting).coerceAtLeast(0)
    }

    fun today(zone: ZoneId? = null, real: Long = System.currentTimeMillis()): LocalDate {
        val at = Instant.ofEpochMilli(now(real))
        return at.atZone(zone ?: zoneAt(at)).toLocalDate()
    }

    fun zoneOn(day: LocalDate, fallback: ZoneId = ZoneId.systemDefault()): ZoneId =
        zoneHistory.lastOrNull { it.from == null || !it.from.isAfter(day) }?.zone
            ?: zoneHistory.lastOrNull()?.zone ?: timezone?.let(ZoneId::of) ?: fallback

    fun zoneAt(at: Instant, fallback: ZoneId = ZoneId.systemDefault()): ZoneId {
        var zone = zoneHistory.firstOrNull()?.zone ?: timezone?.let(ZoneId::of) ?: fallback
        for (h in zoneHistory.drop(1)) {
            if (h.from != null && !at.isBefore(h.from.atStartOfDay(h.zone).toInstant())) zone = h.zone
        }
        return zone
    }

    /** Whether [day] lies in a pause of the researchers: no prompts on it. */
    fun pausedOn(day: LocalDate): Boolean = pauses.any { (from, to) -> !day.isBefore(from) && (to == null || !day.isAfter(to)) }

    /** The quiet history the schedule uses: the server's, with a change not yet confirmed added by its rule. */
    val quietHistory: List<QuietFrom>
        get() = quietPending?.let { QuietFrom.with(quiet, it.from, it.quiet) } ?: quiet

    /** The quiet hours valid on [day]. */
    fun quietOn(day: LocalDate): Quiet? = QuietFrom.on(quietHistory, day)

    /** Whether a module of this study prompts at random times (the quiet hours matter only for those). */
    val hasRandom: Boolean get() = modules.any { it.trigger is Trigger.Random }

    /**
     * The study after a 401 at [now]. One 401 does not end a study: a server restored from a backup or a passing
     * fault must not cost a participant the rest of the study. Only when the server keeps answering 401 for more
     * than [UNAUTHORISED_GRACE_MS] (the researchers deleted the study) is it marked "ended".
     */
    fun unauthorised(now: Long): Study {
        val since = unauthorisedSince ?: now
        return copy(unauthorisedSince = since, status = if (now - since > UNAUTHORISED_GRACE_MS) "ended" else status)
    }

    fun dayIndex(date: LocalDate): Int? =
        firstDay?.let { (date.toEpochDay() - it.toEpochDay()).toInt() + 1 }

    /** The length of the study period in days; null before it is known and for an open-ended study. */
    val periodDays: Int? get() = if (firstDay != null && lastDay != null && !openEnd) dayIndex(lastDay) else null

    fun toJson(): JSONObject = JSONObject()
        .put("code", code).put("secret", secret).put("title", title).put("status", status)
        .put("first_day", firstDay?.toString() ?: JSONObject.NULL)
        .put("last_day", lastDay?.toString() ?: JSONObject.NULL)
        .put("modules", JSONArray(modules.map { moduleJson(it) }))
        .put("unauthorised_since", unauthorisedSince ?: JSONObject.NULL)
        .put("leave_pending", leavePending)
        .put("seed", seed)
        .put("tz", timezone ?: JSONObject.NULL).put("tz_history", JSONArray(zoneHistory.map { it.toJson() }))
        .put("quiet", JSONArray(quiet.map { it.toJson() }))
        .put("quiet_pending", quietPending?.toJson() ?: JSONObject.NULL)
        .put("pauses", JSONArray(pauses.map { (from, to) -> JSONArray(listOf(from.toString(), to?.toString() ?: JSONObject.NULL)) }))
        .put("exit", exit?.toJson() ?: JSONObject.NULL)
        .put("clock", clock?.toJson() ?: JSONObject.NULL)
        .put("server", server)
        .put("min_app_version", minAppVersion)
        .put("look", look?.toJson() ?: JSONObject.NULL)
        .put("summary", summary)
        .put("open_end", openEnd)
        .put("self_date", selfDate ?: JSONObject.NULL)
        .put("sound", sound)
        .put("allow_microphone", allowMicrophone).put("allow_location", allowLocation)
        .put("contact", contact)
        .put("completed_prompts", JSONArray(completedPrompts.toList()))
        .put("prompts_from", promptsFrom ?: JSONObject.NULL)

    companion object {
        /** The most prompts or self-started answers a day the app takes from a study plan (the server allows 50). */
        const val MAX_PER_DAY = 100

        /** How long the server may answer 401 before the app takes the study as deleted: three days. */
        const val UNAUTHORISED_GRACE_MS = 3L * 24 * 3600 * 1000

        /**
         * Reads the study as the server sends it (POST /api/diary/v1/study) or as stored on the device; the server
         * sends neither "unauthorised_since", "leave_pending" nor "quiet_pending", so a fresh copy starts without them;
         * "pauses", "exit" and "clock" have the same shape in both. Defensive: a date that is no date counts as none,
         * and a module that cannot be read is left out (the server may send something newer than this app knows); only
         * a missing "code" throws. The server sends no "server" either: [server] names it (the study's own, kept on the
         * phone), else the stored one counts, and a study stored before there was one has [Api.defaultServer]. "summary" and
         * "open_end" come from the server; "sound" only from the phone (a server's answer has it on). [stored]: the JSON
         * is the phone's own stored copy; only then what the participant allowed the study is read.
         */
        fun fromJson(o: JSONObject, secret: String = o.optString("secret"), server: String? = null, stored: Boolean = false): Study = Study(
            code = o.getString("code"),
            secret = secret,
            title = o.optString("title"),
            status = o.optString("status", "pending"),
            firstDay = o.optStringOrNull("first_day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            lastDay = o.optStringOrNull("last_day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            modules = o.optJSONArray("modules")?.let { arr ->
                (0 until arr.length()).mapNotNull { k -> runCatching { module(arr.getJSONObject(k)) }.getOrNull() }
            } ?: emptyList(),
            unauthorisedSince = if (o.isNull("unauthorised_since")) null else o.optLong("unauthorised_since"),
            leavePending = o.optBoolean("leave_pending", false),
            seed = o.optLong("seed", 0L),
            timezone = o.optStringOrNull("tz")?.takeIf { runCatching { ZoneId.of(it) }.isSuccess },
            zoneHistory = o.optJSONArray("tz_history")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(ZoneFrom::fromJson) }
            } ?: emptyList(),
            quiet = o.optJSONArray("quiet")?.let { arr ->
                (0 until arr.length()).mapNotNull { k -> arr.optJSONObject(k)?.let(QuietFrom::fromJson) }
            } ?: emptyList(),
            quietPending = o.optJSONObject("quiet_pending")?.let(QuietFrom::fromJson),
            pauses = o.optJSONArray("pauses")?.let { arr -> (0 until arr.length()).mapNotNull { k -> pause(arr.optJSONArray(k)) } }
                ?: emptyList(),
            exit = Exit.fromJson(o.optJSONObject("exit")),
            clock = Clock.fromJson(o.optJSONObject("clock")),
            server = server ?: o.optStringOrNull("server") ?: Api.defaultServer,
            minAppVersion = o.optInt("min_app_version", 0),
            look = runCatching { Look.fromJson(o.optJSONObject("look")) }.getOrNull(),
            summary = o.optString("summary").trim(),
            openEnd = o.optBoolean("open_end", false),
            selfDate = o.optStringOrNull("self_date"),
            sound = o.optBoolean("sound", true),
            // only from the phone's own store ([stored]), never from an answer of a server (SEC-02)
            allowMicrophone = stored && o.optBoolean("allow_microphone", false),
            allowLocation = stored && o.optBoolean("allow_location", false),
            contact = o.optString("contact").trim(),
            completedPrompts = o.optJSONArray("completed_prompts")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet(),
            promptsFrom = if (o.isNull("prompts_from")) null else o.optLong("prompts_from", 0L).takeIf { it > 0 },
        )

        /** ["YYYY-MM-DD", "YYYY-MM-DD" or null]; anything else is no pause. */
        private fun pause(a: JSONArray?): Pair<LocalDate, LocalDate?>? {
            if (a == null || a.length() < 1) return null
            val from = runCatching { LocalDate.parse(a.getString(0)) }.getOrNull() ?: return null
            val to = if (a.length() < 2 || a.isNull(1)) null else runCatching { LocalDate.parse(a.getString(1)) }.getOrNull() ?: return null
            return from to to
        }

        private fun module(o: JSONObject): Module {
            val t = o.getJSONObject("trigger")
            val weekdayList = t.optJSONArray("weekdays")
            val weekdays = weekdayList?.let { a -> (0 until a.length()).mapNotNull { k -> a.optInt(k, 0).takeIf { it in 1..7 } }.toSet() }
                ?: (1..7).toSet()
            val trigger = when (t.optString("t")) {
                // bounds a study plan of the server never needs: extreme values could keep the phone busy (AND-9)
                "self" -> Trigger.Self(t.optString("label"), t.optInt("max_per_day", 0).coerceIn(0, MAX_PER_DAY))
                "random" -> Trigger.Random(
                    perDay = t.optInt("per_day", 0).coerceIn(0, MAX_PER_DAY),
                    windows = t.optJSONArray("windows")?.let { a ->
                        (0 until a.length()).mapNotNull { k ->
                            val w = a.optJSONArray(k) ?: return@mapNotNull null
                            val start = Quiet.hhmm(w.optString(0)) ?: return@mapNotNull null
                            val end = Quiet.hhmm(w.optString(1)) ?: return@mapNotNull null
                            start to end
                        }
                    } ?: emptyList(),
                    minGap = t.optInt("min_gap", 0).coerceIn(0, 24 * 60),
                    weekdays = weekdays,
                )
                else -> {
                    val times = t.optJSONArray("times")
                    Trigger.Fixed(
                        times = times?.let { a ->
                            (0 until a.length()).mapNotNull { k -> runCatching { LocalTime.parse(a.getString(k)) }.getOrNull() }
                        } ?: emptyList(),
                        weekdays = weekdays,
                    )
                }
            }
            val days = o.optJSONArray("days")
            // a prompted module that may also be started by the participant ("self" of the module); never on a
            // self module, which has its own label and limit
            val selfStart = if (trigger.prompted) o.optJSONObject("self")?.let { Trigger.Self(it.optString("label"), it.optInt("max_per_day", 0).coerceIn(0, MAX_PER_DAY)) } else null
            return Module(
                key = o.getString("key"),
                name = o.optString("name"),
                trigger = trigger,
                expires = o.optInt("expires", 0).coerceIn(0, 7 * 24 * 60),
                dayFrom = days?.optInt(0, 1) ?: 1,
                dayTo = days?.optInt(1, Int.MAX_VALUE) ?: Int.MAX_VALUE,
                notify = o.optString("notify"),
                reminder = if (trigger.prompted) o.optInt("reminder", 0).coerceIn(0, 24 * 60) else 0,
                offline = o.optBoolean("offline", false),
                selfStart = selfStart,
                selfToday = o.optInt("self_today", 0).coerceAtLeast(0),
            )
        }

        private fun moduleJson(m: Module): JSONObject {
            val t = when (val tr = m.trigger) {
                is Trigger.Fixed -> JSONObject().put("t", "fixed")
                    .put("times", JSONArray(tr.times.map { it.toString() }))
                    .put("weekdays", JSONArray(tr.weekdays.sorted()))
                is Trigger.Random -> JSONObject().put("t", "random").put("per_day", tr.perDay)
                    .put("windows", JSONArray(tr.windows.map { JSONArray(listOf(it.first, it.second)) }))
                    .put("min_gap", tr.minGap).put("weekdays", JSONArray(tr.weekdays.sorted()))
                is Trigger.Self -> JSONObject().put("t", "self").put("label", tr.label).put("max_per_day", tr.maxPerDay)
            }
            return JSONObject().put("key", m.key).put("name", m.name).put("trigger", t).put("expires", m.expires)
                .put("days", JSONArray(listOf(m.dayFrom, m.dayTo))).put("notify", m.notify)
                .put("reminder", m.reminder).put("offline", m.offline).put("self_today", m.selfToday)
                .put("self", m.selfStart?.let { JSONObject().put("label", it.label).put("max_per_day", it.maxPerDay) } ?: JSONObject.NULL)
        }
    }
}

fun JSONObject.optStringOrNull(name: String): String? =
    if (isNull(name) || !has(name)) null else optString(name).ifBlank { null }
