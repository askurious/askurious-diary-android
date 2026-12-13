package de.askurious.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.askurious.app.data.AnswerQueue
import de.askurious.app.data.Api
import de.askurious.app.data.ApiError
import de.askurious.app.data.Quiet
import de.askurious.app.data.Study
import de.askurious.app.data.StudyStore
import de.askurious.app.data.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The join error while answers of an earlier participation in the study still wait to be sent (T7). */
const val REJOIN_PENDING = "rejoin_pending"
/** A study of the same code from another server is on the phone: joining would replace it (its secret, its queue). */
const val SAME_CODE_OTHER_SERVER = "same_code_other_server"
const val REJOIN_WAITING = "rejoin_waiting"

/**
 * The state of the start page and what the participant does there (architecture concept 2026-10-12, K3): the studies,
 * the answers waiting to be sent, and the calls to the server. MainActivity only draws it. A call runs in the model's
 * scope, so turning the phone or a dark-mode switch (a new activity) no longer cancels a leave, a deletion or a join
 * halfway; the screens read the result when it comes.
 */
class MainModel(app: Application) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()

    var studies by mutableStateOf<List<Study>>(emptyList())
        private set

    /** Answers waiting to be sent, per study code (AnswerQueue). */
    var waiting by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** Studies with retained answers needing clarification. */
    var refused by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The phone's clock is off and answers given without a connection wait for it (AnswerQueue.Fate.CLOCK). */
    var clockOff by mutableStateOf(false)
        private set

    /** The studies were read once: until then an empty list means "not read yet", not "no studies". */
    var loaded by mutableStateOf(false)
        private set
    var queueUnreadable by mutableStateOf(false)
        private set

    /**
     * The stored studies are there but cannot be opened now (the Keystore failed): the start page says so with "Try
     * again" instead of "not taking part in a study yet" (audit 2026-10-18, AND-05).
     */
    var studiesUnreadable by mutableStateOf(false)
        private set

    /** Counts the reloads: only the newest one sets the state, one started earlier may end later. */
    private var reloads = 0
    var syncState by mutableStateOf(0L to false); private set

    /** The studies the last sync could not update (SyncWorker, "failed_codes"; UI/UX audit 2026-10-29, AND-04). */
    var syncFailed by mutableStateOf<Set<String>>(emptySet()); private set

    /**
     * A sync in the background (SyncWorker) writes its status at its end: the open screen reads studies and queue
     * again, without a tap (UI/UX audit 2026-10-29, AND-08). Held here, as the preferences keep the listener weakly.
     */
    private val syncWritten = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> reload() }
    private val syncPrefs = context.getSharedPreferences("sync_status", android.content.Context.MODE_PRIVATE)
        .also { it.registerOnSharedPreferenceChangeListener(syncWritten) }

    override fun onCleared() {
        syncPrefs.unregisterOnSharedPreferenceChangeListener(syncWritten)
    }
    var offlineReady by mutableStateOf<Set<Pair<String, String>>>(emptySet()); private set
    var refreshing by mutableStateOf(false); private set
    fun refresh() {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch { try { Sync.all(context) } finally { refreshing = false; reload() } }
    }

    /**
     * Reads the studies and the queue again (after a sync, an entry, a change on the start page). Off the main thread:
     * the first read of a process opens the stored texts with the Keystore (audit 2026-10-13, AN-8).
     */
    fun reload() {
        val mine = ++reloads
        viewModelScope.launch {
            val (s, items, seen) = withContext(Dispatchers.IO) {
                val queue = AnswerQueue(context)
                val items = try { queue.all() } catch (e: java.io.IOException) { null }
                Triple(StudyStore(context).all(), items, queue.seenRefusals())
            }
            val unreadable = withContext(Dispatchers.IO) { StudyStore(context).unreadable() }
            // sealed (SEC-04): opened off the main thread
            val failedCodes = withContext(Dispatchers.IO) { runCatching { de.askurious.app.data.Sync.failedCodes(context).get() }.getOrDefault(emptySet()) }
            val ready = withContext(Dispatchers.IO) {
                val pages = de.askurious.app.data.OfflinePages(context)
                s.flatMap { study -> study.modules.filter { it.offline && pages.usable(study.code, it.key) != null }.map { study.code to it.key } }.toSet()
            }
            if (mine != reloads) return@launch
            offlineReady = ready
            val status = context.getSharedPreferences("sync_status", android.content.Context.MODE_PRIVATE)
            syncState = status.getLong("success", 0) to status.getBoolean("failed", false)
            syncFailed = failedCodes
            studies = s
            studiesUnreadable = unreadable
            queueUnreadable = items == null
            waiting = items.orEmpty().groupingBy { it.study }.eachCount()
            // Legacy refusal notices refer to answers older versions already deleted; never claim those survived.
            // closed notices stay closed until another answer is refused (UX audit 2026-10-16, B5)
            refused = items.orEmpty().filter { it.refusal != null && it.id !in seen }.map { it.study }.toSet()
            clockOff = clockOff(items.orEmpty().size, Api.clockSkew)
            loaded = true
        }
    }

    /** Syncs when the app comes to the front: not while a sync runs, nor again within a few minutes (Sync.allIfDue). */
    fun syncIfDue() {
        viewModelScope.launch { if (Sync.allIfDue(context) != null) reload() }
    }

    var transferring by mutableStateOf(false); private set

    /**
     * The study whose answers the server is deleting: kept here, so a turned phone (a new activity) still shows it
     * and offers no second deletion (UI/UX audit 2026-10-29, AND-02).
     */
    var erasing by mutableStateOf<String?>(null); private set

    /**
     * Sends the waiting answers now (all studies, as a sync does); [done] gets how many of the study [code] went and
     * how many still wait, counted in the queue before and after (UX audit 2026-10-16, B26).
     */
    fun transfer(code: String, done: (sent: Int, left: Int) -> Unit) {
        if (transferring) return
        transferring = true
        viewModelScope.launch {
            fun count() = runCatching { AnswerQueue(context).of(code).size }.getOrDefault(0)
            val before = withContext(Dispatchers.IO) { count() }
            val left = try {
                Sync.all(context)
                withContext(Dispatchers.IO) { count() }
            } finally {
                transferring = false
                reload()
            }
            done((before - left).coerceAtLeast(0), left)
        }
    }

    fun setQuiet(study: Study, quiet: Quiet?) {
        viewModelScope.launch {
            Sync.setQuiet(context, study, quiet)
            reload()
        }
    }

    /**
     * Takes back what the participant allowed the pages of [study]: the microphone ([microphone]) or the location
     * (security audit 2026-11-26, SEC-02). The next question that needs it asks again.
     */
    fun revokeAccess(study: Study, microphone: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val store = StudyStore(context)
                store.modify(study.code) { if (microphone) it.copy(allowMicrophone = false) else it.copy(allowLocation = false) }
            }
            reload()
        }
    }

    /** The notification sound of [study] on or off; kept only on the phone (Study.sound, Alarms.channelOf). */
    fun setSound(study: Study, on: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val store = StudyStore(context)
                store.modify(study.code) { it.copy(sound = on) }
            }
            reload()
        }
    }

    /** Shown as left at once, also while a sync runs; the server hears of it as soon as it can. */
    fun leave(study: Study) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Sync.markLeft(context, study) }
            reload()
            Sync.leave(context, study)
            reload()
        }
    }

    /** Takes the study off the phone, with its queued answers and kept pages. */
    fun remove(code: String, done: (ApiError?) -> Unit) {
        viewModelScope.launch {
            val error = try {
                Sync.forget(context, code)
                null
            } catch (e: java.io.IOException) {
                ApiError("error")
            }
            reload()
            done(error)
        }
    }

    /**
     * Deletes the participant's answers at the server; [done] gets null when they are gone, else the error, and the
     * study stays (its secret).
     */
    fun erase(study: Study, done: (ApiError?) -> Unit) {
        if (erasing != null) return
        erasing = study.code
        viewModelScope.launch {
            val error = try {
                Sync.erase(context, study)
                null
            } catch (e: ApiError) {
                e
            } catch (e: java.io.IOException) {
                ApiError("error")
            } finally {
                erasing = null
            }
            reload()
            done(error)
        }
    }

    /** "Discard unreadable answers": the queue that cannot be read goes, new answers can be kept again (T07-N-2). */
    fun discardQueue(done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { AnswerQueue(context).discardUnreadable() }.isSuccess }
            reload()
            done(ok)
        }
    }

    /** "Close" on the notice of refused answers: it stays away until another answer of [code] is refused (B5). */
    fun clearRefused(code: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { AnswerQueue(context).dismissRefused(code) } }
            reload()
        }
    }

    /**
     * Discards one refused answer for good, the participant's explicit choice in the transfer dialog (B5); [done]
     * gets whether it worked.
     */
    fun discardAnswer(item: AnswerQueue.Item, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { AnswerQueue(context).remove(item.id) }.isSuccess }
            reload()
            done(ok)
        }
    }

    var joinBusy by mutableStateOf(false); private set
    var enrolling by mutableStateOf(false); private set
    private var lookupJob: Job? = null
    private var lookupGeneration = 0
    fun cancelLookup(): Boolean {
        if (enrolling) return false
        lookupGeneration++
        lookupJob?.cancel(); lookupJob = null; joinBusy = false
        joinInfo = null; joinError = null
        return true
    }
    var joinInfo by mutableStateOf<String?>(null); private set
    var joinError by mutableStateOf<ApiError?>(null); private set
    var joinedStudy by mutableStateOf<Study?>(null); private set
    var entryAddress: String? = null; private set
    fun consumedJoin() { joinedStudy = null; entryAddress = null; joinInfo = null; joinError = null }

    /** The join screen closed: what it found or failed with does not show up the next time it opens (B6). */
    fun leftJoin() { cancelLookup() }

    /** The public information of a study for the join screen; [done] gets it or the error. */
    fun lookUp(server: String, code: String, done: (JSONObject?, ApiError?) -> Unit) {
        if (joinBusy) return
        joinBusy = true; joinInfo = null; joinError = null
        val generation = ++lookupGeneration
        lookupJob = viewModelScope.launch {
            try {
                val info = Api.join(server, code)
                ensureActive()
                if (generation == lookupGeneration) { joinInfo = info.toString(); done(info, null) }
            } catch (e: ApiError) {
                if (generation == lookupGeneration) { joinError = e; done(null, e) }
            } finally { if (generation == lookupGeneration) joinBusy = false }
        }
    }

    /**
     * Enrols with the join code [code] of [info] at [server]. When the same study is on the phone already (the
     * participant agreed to join again), the earlier participation is closed first with its own secret (Sync.rejoin):
     * its waiting answers never go to the new person. [done] gets the new study or the error.
     */
    fun enrol(server: String, code: String, info: JSONObject, done: (Study?, ApiError?) -> Unit) {
        if (joinBusy) return
        joinBusy = true; enrolling = true; joinError = null; joinedStudy = null
        viewModelScope.launch {
            try {
                // answers of an earlier participation in this study still waiting: sent first, else no new one,
                // which would discard them (audit 2026-10-17, T7)
                val earlier = withContext(Dispatchers.IO) { StudyStore(context).get(info.optString("code")) }
                // the phone keeps one study per code: one of another server stays, with its secret and its answers
                if (earlier != null && !StudyStore.sameServer(earlier.server, server)) throw ApiError(SAME_CODE_OTHER_SERVER)
                if (earlier != null && !Sync.sendBeforeRejoin(context, earlier))
                    throw ApiError(if (Sync.waitingBeforeRejoin(context, earlier)) REJOIN_WAITING else REJOIN_PENDING)
                val r = Api.enrol(server, code)
                val secret = r.optString("secret").ifBlank { throw ApiError("error") }
                // a personal code connected this phone to its participation again ("rejoined"): the server's status,
                // so that a participation past its entry questionnaire does not begin anew
                val rejoined = r.optBoolean("rejoined")
                val status = if (rejoined) r.optString("status").ifBlank { "pending" } else "pending"
                val study = Study.fromJson(JSONObject(info.toString()).put("status", status).put("summary", info.optString("description")).put("modules", JSONArray()), secret, server)
                val store = StudyStore(context)
                val old = withContext(Dispatchers.IO) { store.get(study.code) }
                // the notification sound is the phone's: it stays when the study is joined again
                val kept = study.copy(sound = old?.sound ?: study.sound)
                when {
                    // the same participation again (personal code): what the phone keeps for it stays
                    old != null && rejoined -> Sync.reconnect(context, kept)
                    old != null -> Sync.rejoin(context, old, kept)
                    else -> withContext(Dispatchers.IO) { store.put(kept) }
                }
                // fetched and stored like every sync, so that the reminders are planned at once (a personal code that
                // joins an active participation again opens no entry questionnaire); the pages for answering without
                // a connection follow without holding up the join
                val fresh = try { Sync.one(context, kept, pages = false) } catch (_: ApiError) { kept }
                viewModelScope.launch { Sync.refreshPages(context, fresh) }
                entryAddress = r.optString("url").takeIf { it.isNotBlank() && it != "null" }
                joinedStudy = fresh
                reload()
                done(fresh, null)
            } catch (e: ApiError) {
                joinError = e; done(null, e)
            } catch (e: java.io.IOException) {
                joinError = ApiError("error"); done(null, joinError)
            } catch (e: org.json.JSONException) {
                // the server's answer lacks something this app needs
                joinError = ApiError("error"); done(null, joinError)
            } finally { joinBusy = false; enrolling = false }
        }
    }

    companion object {
        /**
         * Whether the start page says the phone's clock is wrong: answers wait and the server's clock (from its Date
         * header) differs by more than [AnswerQueue.MAX_SKEW_MS].
         */
        fun clockOff(waiting: Int, skew: Long?): Boolean = waiting > 0 && skew?.let { Math.abs(it) > AnswerQueue.MAX_SKEW_MS } == true
    }
}
