package com.js8call.example.storeforward

/**
 * The store-and-forward lists and their rules, without storage: messages this station holds for
 * others (relayed and posted), and offers from other stations that hold messages for us.
 * [HeldStore] keeps a HeldBook in a JSON file. Pure logic: unit-tested and fuzzed (`HeldBookFuzz`).
 */
class HeldBook(held: List<Held> = emptyList(), waiting: List<Waiting> = emptyList(), nextId: Int = 1) {
    /** A message another station says it has for us (from YES MSG ID / HEARTBEAT … MSG ID / NEXT MSG ID). */
    data class Waiting(val station: String, val id: Int, val seenMs: Long, val askedMs: Long? = null)

    var held: List<Held> = held
        private set
    var waiting: List<Waiting> = waiting
        private set

    /** The id the next held message gets; never reuses an id already held. */
    var nextId: Int = maxOf(nextId, (held.maxOfOrNull { it.id } ?: 0) + 1)
        private set

    /** Holds a new message and returns it with its id. A relay first makes room under the cap. */
    fun add(h: Held, now: Long): Held {
        val withId = h.copy(id = nextId++)
        if (h.kind == Held.Kind.RELAY) held = Held.makeRoomForRelay(held.filter { Held.kept(it, now) })
        held = held + withId
        return withId
    }

    fun update(h: Held) {
        held = held.map { if (it.id == h.id) h else it }
    }
    fun delete(id: Int) {
        held = held.filterNot { it.id == id }
    }

    /** Records that message [id] went out to [who]. */
    fun markSent(id: Int, who: String, now: Long) {
        held =
            held.map {
                if (it.id ==
                    id
                ) {
                    it.copy(deliveredTo = it.deliveredTo + Held.base(who), sends = it.sends + 1, lastSentMs = now)
                } else {
                    it
                }
            }
    }

    /** The posted copy of a report, if it is posted. */
    fun postedFor(reportId: String): Held? = held.lastOrNull { it.kind == Held.Kind.POSTED && it.reportId == reportId }

    /** Same text from the same sender to the same place already held (a repeated MSG TO:). */
    fun duplicate(to: String, from: String, text: String): Boolean =
        held.any { it.kind == Held.Kind.RELAY && it.to.equals(to, true) && it.from.equals(from, true) && it.text == text }

    /**
     * Drops expired posts (a day past expiry, for the list), relayed group messages a day past
     * their window, relayed messages for one station after 30 days (7 once delivered), and offers
     * not seen for 3 days. True if anything was dropped.
     */
    fun prune(now: Long): Boolean {
        val keep = held.filter { Held.kept(it, now) }
        val w = waiting.filter { now - it.seenMs < WAITING_KEEP_MS }
        if (keep.size == held.size && w.size == waiting.size) return false
        held = keep
        waiting = w
        return true
    }

    /** [station] says it has message [id] for us. Anyone can say so: only the newest offers are kept. */
    fun addWaiting(station: String, id: Int, now: Long) {
        val s = Held.base(station)
        waiting = if (waiting.any { Held.base(it.station) == s && it.id == id }) {
            waiting.map { if (Held.base(it.station) == s && it.id == id) it.copy(seenMs = now) else it }
        } else {
            (waiting + Waiting(station, id, now)).sortedBy { it.seenMs }.takeLast(MAX_WAITING)
        }
    }

    fun markAsked(station: String, id: Int, now: Long) {
        waiting = waiting.map { if (it.station == station && it.id == id) it.copy(askedMs = now) else it }
    }

    /** A message arrived from [station]: offers from it that we asked for are done. True if any were. */
    fun gotFrom(station: String, id: Int?): Boolean {
        val s = Held.base(station)
        val w = waiting.filterNot { Held.base(it.station) == s && (id == null || it.id == id) && it.askedMs != null }
        if (w.size == waiting.size) return false
        waiting = w
        return true
    }

    fun dismissWaiting(station: String, id: Int) {
        waiting = waiting.filterNot { it.station == station && it.id == id }
    }

    companion object {
        /** Most offers ("I have a message for you") remembered at once. */
        const val MAX_WAITING = 100
        const val WAITING_KEEP_MS = 3 * 24 * 3600_000L
    }
}
