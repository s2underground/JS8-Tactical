package com.js8call.example.dashboard

/**
 * Slows down PIN guessing on the mesh dashboard. When one address gets the PIN wrong [perClient]
 * times within [windowMs], it is refused for [windowMs]. Because addresses on a mesh are easy to
 * change, [overall] wrong PINs from everyone together within [windowMs] refuse every address for
 * [windowMs]. A right PIN clears that address's count. Thread-safe; time is passed in so tests
 * control it.
 */
class PinGuard(
    private val perClient: Int = 5,
    private val overall: Int = 20,
    private val windowMs: Long = 5 * 60_000L,
    private val maxClients: Int = 256
) {
    private class Client(val failures: ArrayDeque<Long> = ArrayDeque(), var lockedUntil: Long = 0)

    private val clients = LinkedHashMap<String, Client>()
    private val allFailures = ArrayDeque<Long>()
    private var allLockedUntil = 0L

    /** How long [client] must wait before a PIN is checked again; 0 when it may try now. */
    @Synchronized
    fun lockedForMs(client: String, now: Long): Long {
        val mine = clients[client]?.lockedUntil ?: 0L
        return (maxOf(mine, allLockedUntil) - now).coerceAtLeast(0)
    }

    @Synchronized
    fun fail(client: String, now: Long) {
        trim(allFailures, now)
        allFailures.addLast(now)
        if (allFailures.size >= overall) {
            allLockedUntil = now + windowMs
            allFailures.clear()
        }
        val c = clients.remove(client) ?: Client()
        trim(c.failures, now)
        c.failures.addLast(now)
        if (c.failures.size >= perClient) {
            c.lockedUntil = now + windowMs
            c.failures.clear()
        }
        clients[client] = c
        // Forget the least recently failing addresses first; a locked one stays locked by the overall
        // count if someone floods the table to push it out.
        while (clients.size > maxClients) clients.remove(clients.keys.first())
    }

    @Synchronized
    fun succeed(client: String) {
        clients.remove(client)
    }

    private fun trim(q: ArrayDeque<Long>, now: Long) {
        while (q.isNotEmpty() && now - q.first() >= windowMs) q.removeFirst()
    }
}
