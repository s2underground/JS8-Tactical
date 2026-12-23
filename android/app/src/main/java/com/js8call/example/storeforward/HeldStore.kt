package com.js8call.example.storeforward

import android.annotation.SuppressLint
import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.preference.PreferenceManager
import com.js8call.example.util.quietly
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Messages this station holds for others (relayed and posted), and messages other stations
 * have said they hold for us. Kept in one small JSON file; the lists are short.
 */
class HeldStore private constructor(private val ctx: Context) {

    private val file = File(ctx.filesDir, "store_forward.json")
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(ctx)

    private var book = HeldBook()
    private var loaded = false

    private val _changes = MutableLiveData(0)

    /** Bumped on any change, for screens to redraw. */
    val changes: LiveData<Int> = _changes
    private fun bump() = _changes.postValue((_changes.value ?: 0) + 1)

    @Synchronized private fun load() {
        if (loaded) return
        loaded = true
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        val nextId = o.optInt("nextId", 1)
        val held = o.optJSONArray("held")?.let { a ->
            (0 until a.length()).mapNotNull { i -> runCatching { decode(a.getJSONObject(i)) }.getOrNull() }
        }.orEmpty()
        val waiting = o.optJSONArray("waiting")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                runCatching {
                    val w = a.getJSONObject(i)
                    HeldBook.Waiting(
                        w.getString("station"),
                        w.getInt("id"),
                        w.getLong("seen"),
                        if (w.has("asked")) w.getLong("asked") else null
                    )
                }.getOrNull()
            }
        }.orEmpty()
        book = HeldBook(held, waiting, nextId)
    }

    /** Writes happen off the caller's thread (often the main thread), in order, one at a time. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "held-store").apply { isDaemon = true } }

    @Synchronized private fun save() {
        val o = JSONObject()
        o.put("nextId", book.nextId)
        o.put("held", JSONArray().apply { book.held.forEach { put(encode(it)) } })
        o.put(
            "waiting",
            JSONArray().apply {
                book.waiting.forEach { w ->
                    put(
                        JSONObject().put("station", w.station).put("id", w.id).put("seen", w.seenMs).apply {
                            w.askedMs?.let { put("asked", it) }
                        }
                    )
                }
            }
        )
        val text = o.toString()
        io.execute {
            // Whole file or nothing: a crash mid-write leaves the previous version.
            quietly {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    file.writeText(text)
                    tmp.delete()
                }
            }
        }
        bump()
    }

    @Synchronized fun all(): List<Held> {
        load()
        return book.held
    }

    @Synchronized fun waiting(): List<HeldBook.Waiting> {
        load()
        return book.waiting
    }

    /** Holds a new message and returns it with its id. */
    @Synchronized fun add(h: Held): Held {
        load()
        return book.add(h, System.currentTimeMillis()).also { save() }
    }

    @Synchronized fun update(h: Held) {
        load()
        book.update(h)
        save()
    }

    @Synchronized fun delete(id: Int) {
        load()
        book.delete(id)
        save()
    }

    /** Records that [id] went out to [who]. */
    @Synchronized fun markSent(id: Int, who: String, now: Long) {
        load()
        book.markSent(id, who, now)
        save()
    }

    /** The posted copy of a report, if it is posted. */
    @Synchronized fun postedFor(reportId: String): Held? {
        load()
        return book.postedFor(reportId)
    }

    /** Same text from the same sender to the same place already held (a repeated MSG TO:). */
    @Synchronized fun duplicate(to: String, from: String, text: String): Boolean {
        load()
        return book.duplicate(to, from, text)
    }

    /** Drops what has expired (see [HeldBook.prune]). */
    @Synchronized fun prune(now: Long) {
        load()
        if (book.prune(now)) save()
    }

    @Synchronized fun addWaiting(station: String, id: Int, now: Long) {
        load()
        book.addWaiting(station, id, now)
        save()
    }

    @Synchronized fun markAsked(station: String, id: Int, now: Long) {
        load()
        book.markAsked(station, id, now)
        save()
    }

    /** A message arrived from [station]: whatever it offered is now in the Inbox. */
    @Synchronized fun gotFrom(station: String, id: Int?) {
        load()
        if (book.gotFrom(station, id)) save()
    }

    @Synchronized fun dismissWaiting(station: String, id: Int) {
        load()
        book.dismissWaiting(station, id)
        save()
    }

    /** Hold MSG TO: messages for other stations (desktop JS8Call: on unless relaying is turned off). */
    val holdEnabled: Boolean get() = prefs.getBoolean(KEY_HOLD, true)

    /** Answer QUERY MSGS / QUERY MSG and mention waiting messages in heartbeat ACKs (with auto-reply on). */
    val serveEnabled: Boolean get() = prefs.getBoolean(KEY_SERVE, true)

    var postNoticeShown: Boolean
        get() = prefs.getBoolean(KEY_POST_NOTICE, false)
        set(v) {
            prefs.edit().putBoolean(KEY_POST_NOTICE, v).apply()
        }

    private fun encode(h: Held) = JSONObject().apply {
        put("id", h.id)
        put("to", h.to)
        put("from", h.from)
        put("text", h.text)
        put("received", h.receivedMs)
        put("kind", h.kind.name)
        h.expiresMs?.let { put("expires", it) }
        put("delivered", JSONArray(h.deliveredTo.toList()))
        put("sends", h.sends)
        h.lastSentMs?.let { put("lastSent", it) }
        h.submode?.let { put("submode", it) }
        h.reportId?.let { put("report", it) }
        h.via?.let { put("via", it) }
    }

    private fun decode(o: JSONObject) = Held(
        id = o.getInt("id"), to = o.getString("to"), from = o.getString("from"), text = o.getString("text"),
        receivedMs = o.getLong("received"), kind = Held.Kind.valueOf(o.optString("kind", "RELAY")),
        expiresMs = if (o.has("expires")) o.getLong("expires") else null,
        deliveredTo = o.optJSONArray("delivered")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
        sends = o.optInt("sends", 0),
        lastSentMs = if (o.has("lastSent")) o.getLong("lastSent") else null,
        submode = if (o.has("submode")) o.getInt("submode") else null,
        reportId = if (o.has("report")) o.getString("report") else null,
        via = if (o.has("via")) o.getString("via") else null
    )

    companion object {
        const val KEY_HOLD = "sf_hold_enabled"
        const val KEY_SERVE = "sf_serve_enabled"
        const val KEY_POST_NOTICE = "sf_post_notice_shown"

        // Holds only the application context (see of()), which lives as long as the process.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: HeldStore? = null
        fun of(ctx: Context): HeldStore =
            instance ?: synchronized(this) { instance ?: HeldStore(ctx.applicationContext).also { instance = it } }
    }
}
