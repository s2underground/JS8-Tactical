package com.js8call.example.network

import java.util.Locale

/**
 * Spots waiting to go to PSK Reporter. A station heard again on the same band within the hour
 * replaces its waiting spot instead of adding another, and once that spot has gone out the
 * station isn't queued again on that band until the hour is up. Pure logic: unit-tested.
 */
class PskSpotQueue(private val cacheTimeoutSeconds: Long = 3600L) {
    private val spots = ArrayDeque<PskReporterPacket.Spot>()
    private val lastQueued = HashMap<String, Long>()

    val size: Int @Synchronized get() = spots.size

    @Synchronized fun isEmpty() = spots.isEmpty()

    /** Queues a spot heard at [nowSeconds]. Blank callsigns are ignored. */
    @Synchronized
    fun add(call: String, grid: String, snr: Int, frequencyHz: Long, mode: String, timestampSeconds: Long, nowSeconds: Long) {
        val c = call.trim().uppercase(Locale.US)
        if (c.isBlank()) return
        val spot = PskReporterPacket.Spot(
            c,
            grid.trim().uppercase(Locale.US),
            snr,
            frequencyHz,
            mode.trim().uppercase(Locale.US),
            timestampSeconds
        )
        val band = PskReporterPacket.bandKey(frequencyHz)
        val key = "${c}_$band"
        val previous = lastQueued[key]
        if (previous == null || previous < nowSeconds - cacheTimeoutSeconds) {
            spots.addLast(spot)
            lastQueued[key] = nowSeconds
        } else {
            val i = spots.indexOfLast { it.call == c && PskReporterPacket.bandKey(it.frequencyHz) == band }
            if (i >= 0) {
                spots[i] = spot
                lastQueued[key] = nowSeconds
            }
        }
        lastQueued.entries.removeAll { nowSeconds - it.value > cacheTimeoutSeconds * 2 }
    }

    @Synchronized fun peek(): PskReporterPacket.Spot? = spots.firstOrNull()

    @Synchronized fun pop(): PskReporterPacket.Spot? = spots.removeFirstOrNull()

    /** Puts spots that were taken but not sent back at the front, in their order. */
    @Synchronized fun pushFront(taken: List<PskReporterPacket.Spot>) {
        for (i in taken.indices.reversed()) spots.addFirst(taken[i])
    }

    @Synchronized fun clear() {
        spots.clear()
        lastQueued.clear()
    }
}
