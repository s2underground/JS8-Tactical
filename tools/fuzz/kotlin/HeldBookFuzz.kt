package com.js8call.example.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.js8call.example.storeforward.Held
import com.js8call.example.storeforward.HeldBook

/**
 * The store-and-forward lists under any sequence of operations. Other stations drive most of
 * them: anyone can ask us to hold a message (MSG TO:) or say they hold one for us.
 *
 * Checks: nothing throws; ids are unique and below nextId; relayed holds never pass the cap, and
 * the operator's own posts are never pushed out to make room; offers never pass their cap and
 * are unique per base callsign and id.
 */
object HeldBookFuzz {
    private val CALLS = listOf("K1ABC", "K1ABC/P", "W2/K1ABC", "N0CALL", "@TEAM", "@ALLCALL")

    @JvmStatic
    fun fuzzerTestOneInput(d: FuzzedDataProvider) {
        val book = HeldBook(nextId = d.consumeInt(-5, 5))
        var now = d.consumeLong(0, 4_000_000_000_000L)
        val posts = HashSet<Int>()
        repeat(d.consumeInt(0, 400)) {
            now += d.consumeLong(0, 3 * 24 * 3600_000L)
            val call = if (d.consumeBoolean()) d.pickValue(CALLS) else d.consumeAsciiString(10)
            when (d.consumeInt(0, 8)) {
                0, 1 -> {
                    // Adding a relay also clears out whatever has expired, posts included.
                    posts.removeAll { id -> book.held.firstOrNull { it.id == id }?.let { !Held.kept(it, now) } ?: true }
                    book.add(Held(0, call, d.pickValue(CALLS), d.consumeAsciiString(20), now, Held.Kind.RELAY), now)
                }

                2 ->
                    posts +=
                        book.add(
                            Held(
                                0,
                                call,
                                "N0CALL",
                                "POST",
                                now,
                                Held.Kind.POSTED,
                                expiresMs = if (d.consumeBoolean()) {
                                    null
                                } else {
                                    now +
                                        d.consumeLong(0, 1_000_000)
                                }
                            ),
                            now
                        ).id

                3 -> book.held.randomOrNull(d)?.let { book.markSent(it.id, call, now) }

                4 -> book.held.randomOrNull(d)?.let {
                    book.delete(it.id)
                    posts -= it.id
                }

                5 -> book.addWaiting(call, d.consumeInt(0, 50), now)

                6 -> book.waiting.randomOrNull(d)?.let { book.markAsked(it.station, it.id, now) }

                7 -> book.gotFrom(call, if (d.consumeBoolean()) null else d.consumeInt(0, 50))

                8 -> {
                    book.prune(now)
                    posts.retainAll(book.held.map { it.id }.toSet()) // expired posts may go here
                }
            }
            val ids = book.held.map { it.id }
            check(ids.size == ids.toSet().size) { "duplicate id" }
            check(ids.all { it < book.nextId }) { "id not below nextId" }
            check(book.held.count { it.kind == Held.Kind.RELAY } <= Held.MAX_RELAY_HOLDS) { "relay cap" }
            check(book.held.map { it.id }.containsAll(posts)) { "a post was pushed out" }
            check(book.waiting.size <= HeldBook.MAX_WAITING) { "offer cap" }
            val keys = book.waiting.map { Held.base(it.station) to it.id }
            check(keys.size == keys.toSet().size) { "duplicate offer" }
        }
    }

    private fun <T> List<T>.randomOrNull(d: FuzzedDataProvider): T? = if (isEmpty()) null else this[d.consumeInt(0, size - 1)]
}
