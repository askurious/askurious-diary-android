package de.askurious.app.data

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.SharedPreferences
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** One sealed answer per transaction. Indexed identifiers are keyed, opaque tags; times and forms stay sealed.
 * Migration commits the entire old queue before removing it. A committed marker prevents resurrection after a
 * crash between the two stores. Corruption fails closed: SQLite's default delete-and-recreate is forbidden.
 * Schema 2 adds `start_day`, the keyed tag of the UTC date of `started`, so the daily count of self-started answers
 * opens only the answers started near that day; rows of schema 1 get it once after the upgrade ([backfill]), a row
 * that cannot be opened then keeps NULL and is still counted (it is opened as before).
 */
internal class QueueDatabase(context: Context, private val prefs: SharedPreferences, private val sealer: Sealer) {
    private val app = context.applicationContext
    private val helper = helper(app)
    private var indexKey: ByteArray? = null

    private fun tag(kind: String, value: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(indexKey ?: throw IOException("Queue index unavailable"), "HmacSHA256"))
        return Base64.getEncoder().encodeToString(mac.doFinal("$kind:$value".toByteArray(Charsets.UTF_8)))
    }

    private fun initialise(db: SQLiteDatabase) {
        if (indexKey != null) return
        val raw = db.rawQuery("SELECT value FROM metadata WHERE name='index'", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (raw != null) {
            // opened once per process: the queue is made anew for every call, and opening asks the Keystore
            indexKey = opened(raw) ?: run {
                val plain = sealer.open(raw, "queue-index") ?: throw IOException("Queue index cannot be decrypted")
                Base64.getDecoder().decode(plain).also { remember(raw, it) }
            }
        } else {
            val old = SealedText(prefs, "items", sealer, "queue").read()
            if (old.unreadable) throw IOException("Legacy answers cannot be decrypted")
            // Parse every item before changing either store. A malformed tail must not silently disappear.
            val items = old.text?.let { text -> JSONArray(text).let { array ->
                (0 until array.length()).map { AnswerQueue.Item.fromJson(array.getJSONObject(it)) }
            } }.orEmpty()
            val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val sealedKey = sealer.seal(Base64.getEncoder().encodeToString(key), "queue-index")
            db.beginTransaction()
            try {
                indexKey = key
                items.forEach { insert(db, it) }
                db.execSQL("INSERT INTO metadata(name,value) VALUES('index',?)", arrayOf(sealedKey))
                db.setTransactionSuccessful()
            } catch (e: Exception) {
                indexKey = null
                throw e
            } finally {
                try { db.endTransaction() } catch (e: Exception) { indexKey = null; throw e }
            }
        }
        // Retry cleanup after a previous process committed migration but could not remove preferences; only while
        // there is something to remove, so that reading the queue writes nothing
        if (prefs.contains("items")) {
            try {
                SealedText(prefs, "items", sealer, "queue").remove(durable = true)
            } catch (e: Exception) { indexKey = null; throw e }
        }
    }

    /** The index key of the sealed [raw] if this process opened it already with the Keystore. */
    private fun opened(raw: String): ByteArray? =
        if (sealer === KeystoreSealer) synchronized(OPENED) { OPENED[raw]?.copyOf() } else null

    private fun remember(raw: String, key: ByteArray) {
        if (sealer === KeystoreSealer) synchronized(OPENED) { OPENED.clear(); OPENED[raw] = key.copyOf() }
    }

    /**
     * Gives the rows of schema 1 their `start_day` once (marker 'start_day' in metadata). Best effort: a row that
     * cannot be opened keeps NULL, which [selfStarted] still returns, so no answer drops out of the daily count.
     */
    private fun backfill(db: SQLiteDatabase) {
        val done = db.rawQuery("SELECT 1 FROM metadata WHERE name='start_day'", null).use { it.moveToFirst() }
        if (done) return
        db.beginTransaction()
        try {
            db.query("answers", arrayOf("id", "body"), "start_day IS NULL", null, null, null, "rowid").use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val item = runCatching {
                        sealer.open(cursor.getString(1), "queue-row:$id")?.let { AnswerQueue.Item.fromJson(JSONObject(it)) }
                    }.getOrNull()?.takeIf { it.id == id } ?: continue
                    db.update("answers", ContentValues().apply { put("start_day", startDay(item)) }, "id=?", arrayOf(id))
                }
            }
            db.execSQL("INSERT OR REPLACE INTO metadata(name,value) VALUES('start_day','done')")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun startDay(item: AnswerQueue.Item): String =
        tag("start", Instant.ofEpochMilli(item.started).atZone(ZoneOffset.UTC).toLocalDate().toString())

    private fun <T> access(action: (SQLiteDatabase) -> T): T = synchronized(SealedText.LOCK) {
        try {
            val db = helper.writableDatabase
            initialise(db)
            backfill(db)
            action(db)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Queued answers cannot be accessed", e)
        }
    }

    /**
     * The sealed row of [item]; an [AnswerTooLargeException] when it would be longer than a cursor reads ([MAX_BODY],
     * SEC-03): written all the same, the row made every later read of the queue fail, for every study.
     */
    private fun sealedRow(item: AnswerQueue.Item): String {
        if (AnswerQueue.tooLarge(item.form)) throw AnswerTooLargeException()
        val sealed = sealer.seal(item.toJson().toString(), "queue-row:${item.id}")
        if (sealed.length > MAX_BODY) throw AnswerTooLargeException()
        return sealed
    }

    private fun insert(db: SQLiteDatabase, item: AnswerQueue.Item) {
        val sealed = sealedRow(item)
        val values = ContentValues().apply {
            put("id", item.id)
            put("study", tag("study", item.study))
            put("module", tag("module", item.module))
            put("prompt", tag("prompt", item.due?.toString() ?: "self"))
            put("day", tag("day", Instant.ofEpochMilli(item.completed).atZone(ZoneOffset.UTC).toLocalDate().toString()))
            put("start_day", startDay(item))
            put("body", sealed)
        }
        db.insertOrThrow("answers", null, values)
    }

    private fun read(db: SQLiteDatabase, where: String? = null, args: Array<String>? = null): List<AnswerQueue.Item> =
        db.query("answers", arrayOf("id", "body", "study", "module", "prompt"), where, args, null, null, "rowid").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val plain = sealer.open(cursor.getString(1), "queue-row:$id")
                        ?: throw IOException("Queued answer cannot be decrypted")
                    val item = AnswerQueue.Item.fromJson(JSONObject(plain))
                    if (item.id != id) throw IOException("Queued answer identity mismatch")
                    // the index columns are not sealed with the row: a row filed under another study, module or
                    // prompt than its own content names is not taken (security audit 2026-11-26, SEC-12)
                    if (cursor.getString(2) != tag("study", item.study) || cursor.getString(3) != tag("module", item.module) ||
                        cursor.getString(4) != tag("prompt", item.due?.toString() ?: "self")) {
                        throw IOException("Queued answer index mismatch")
                    }
                    add(item)
                }
            }
        }

    fun all(): List<AnswerQueue.Item> = access { read(it) }
    fun of(study: String): List<AnswerQueue.Item> = access { read(it, "study=?", arrayOf(tag("study", study))) }
    fun get(id: String): AnswerQueue.Item? = access { read(it, "id=?", arrayOf(id)).firstOrNull() }

    fun add(item: AnswerQueue.Item): AnswerQueue.Item = access { db ->
        db.beginTransaction()
        try {
            val result = read(db, "id=?", arrayOf(item.id)).firstOrNull() ?: item.also { insert(db, it) }
            db.setTransactionSuccessful()
            result
        } finally { db.endTransaction() }
    }

    fun remove(id: String): Unit = access { it.delete("answers", "id=?", arrayOf(id)); Unit }

    /**
     * Deletes the whole queue (the database file with its index key, and the legacy store): only on the participant's
     * explicit "discard" of a queue that cannot be read any more (Abgleich 2026-10-15, T07-N-2). The next access
     * creates an empty queue, so new answers can be kept again.
     */
    fun discard(): Unit = synchronized(SealedText.LOCK) {
        indexKey = null
        runCatching { helper.close() }
        if (!app.deleteDatabase("answers.db") && app.getDatabasePath("answers.db").exists()) {
            throw IOException("Queue database could not be deleted")
        }
        SealedText(prefs, "items", sealer, "queue").remove(durable = true)
    }
    fun removeStudy(study: String): Unit = access { it.delete("answers", "study=?", arrayOf(tag("study", study))); Unit }

    fun update(id: String, transform: (AnswerQueue.Item) -> AnswerQueue.Item): Unit = access { db ->
        db.beginTransaction()
        try {
            read(db, "id=?", arrayOf(id)).firstOrNull()?.let { previous ->
                val item = transform(previous)
                require(item.id == id && item.study == previous.study && item.module == previous.module && item.due == previous.due)
                if (item != previous) {
                    val values = ContentValues().apply {
                        put("body", sealedRow(item))
                        put("day", tag("day", Instant.ofEpochMilli(item.completed).atZone(ZoneOffset.UTC).toLocalDate().toString()))
                        put("start_day", startDay(item))
                    }
                    db.update("answers", values, "id=?", arrayOf(id))
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun has(study: String, module: String, due: Long): Boolean = access { db ->
        // only one the server may still take: one refused for good is no opened prompt (AnswerQueue.Item.counts)
        read(db, "study=? AND module=? AND prompt=?",
            arrayOf(tag("study", study), tag("module", module), tag("prompt", due.toString()))).any { it.counts }
    }

    fun today(study: String, module: String, now: Long, zone: ZoneId): Int = access { db ->
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var utc = date.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDate()
        val last = date.plusDays(1).atStartOfDay(zone).minusNanos(1).withZoneSameInstant(ZoneOffset.UTC).toLocalDate()
        val days = mutableListOf<String>()
        while (!utc.isAfter(last)) { days.add(tag("day", utc.toString())); utc = utc.plusDays(1) }
        read(db, "study=? AND module=? AND prompt=? AND day IN (${days.joinToString(",") { "?" }})",
            (listOf(tag("study", study), tag("module", module), tag("prompt", "self")) + days).toTypedArray())
            .count { Instant.ofEpochMilli(it.completed).atZone(zone).toLocalDate() == date && it.counts }
    }

    /**
     * The self-started answers (no prompt) of [module] in [study] that may have been started on the local date [date]
     * in any time zone: those started on the UTC dates [date] - 1 to [date] + 1 (offsets lie between -12 and +14 hours),
     * and rows without `start_day` ([backfill]). The caller checks the exact local date; only these rows are opened.
     */
    fun selfStarted(study: String, module: String, date: LocalDate): List<AnswerQueue.Item> = access { db ->
        val days = (-1L..1L).map { tag("start", date.plusDays(it).toString()) }
        read(db, "study=? AND module=? AND prompt=? AND (start_day IN (?,?,?) OR start_day IS NULL)",
            (listOf(tag("study", study), tag("module", module), tag("prompt", "self")) + days).toTypedArray())
    }

    companion object {
        /** The longest sealed row written: a cursor reads at most 2 MB of one row (CursorWindow). */
        const val MAX_BODY = 1_800_000

        /** The opened index key per sealed text, in this process only ([opened]). */
        private val OPENED = HashMap<String, ByteArray>()

        private var shared: SQLiteOpenHelper? = null
        private fun helper(context: Context): SQLiteOpenHelper = synchronized(SealedText.LOCK) {
            shared ?: object : SQLiteOpenHelper(context, "answers.db", null, 2,
                DatabaseErrorHandler { throw IOException("Queue database corrupt; original retained") }) {
                override fun onConfigure(db: SQLiteDatabase) {
                    // no write-ahead log (the default from Android 9): what is deleted there is not overwritten by
                    // secure_delete and stays in answers.db-wal until a later checkpoint. The queue is small; the
                    // rollback journal is fast enough and is deleted after every transaction (SEC-12)
                    db.disableWriteAheadLogging()
                    db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
                    db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
                    db.rawQuery("PRAGMA synchronous=FULL", null).use { it.moveToFirst() }
                }
                override fun onCreate(db: SQLiteDatabase) {
                    db.execSQL("CREATE TABLE metadata(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE answers(id TEXT PRIMARY KEY, study TEXT NOT NULL, module TEXT NOT NULL, prompt TEXT NOT NULL, day TEXT NOT NULL, body TEXT NOT NULL, start_day TEXT)")
                    db.execSQL("CREATE INDEX answers_prompt ON answers(study,module,prompt)")
                    db.execSQL("CREATE INDEX answers_day ON answers(study,module,prompt,day)")
                    db.execSQL("CREATE INDEX answers_start ON answers(study,module,prompt,start_day)")
                }
                // 1 -> 2: the column start_day (NULL for the rows kept so far, filled by backfill) and its index; in
                // the upgrade's transaction, so a failure leaves schema 1 and every row as they were
                override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    if (oldVersion != 1 || newVersion != 2) throw IOException("Unsupported queue schema; original retained")
                    db.execSQL("ALTER TABLE answers ADD COLUMN start_day TEXT")
                    db.execSQL("CREATE INDEX answers_start ON answers(study,module,prompt,start_day)")
                }
            }.also { shared = it }
        }

        internal fun closeForTest() = synchronized(SealedText.LOCK) { shared?.close(); shared = null }
    }
}
