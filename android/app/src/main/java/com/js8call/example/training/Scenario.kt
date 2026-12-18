package com.js8call.example.training

/**
 * A training scenario: scripted traffic that the JS8-Training build plays into the app as if it
 * came off the air, with a briefing, timed history notes and a debrief. Read from a scenario file
 * by [ScenarioParser]; the format is documented in docs/training-scenarios.md.
 *
 * Plain Kotlin with no Android classes, so it is unit-tested off the device.
 */
data class Scenario(
    val id: String,
    val title: String,
    val kind: Kind,
    val summary: String,
    /** Shown before playback starts: for a historical scenario, what is reconstructed and what is invented. */
    val disclaimer: String?,
    /** Wall-clock time the scenario starts at, for the scenario clock (null: show elapsed time only). */
    val startUtcMs: Long?,
    /** IANA time zone the scenario clock is shown in (null: UTC). */
    val timeZone: String?,
    /** The trainee's station during playback. */
    val operator: Operator?,
    /** Dial frequency the scenario is "heard" on, in Hz (null: leave the band alone). */
    val dialHz: Long?,
    /** Groups the trainee watches during the scenario (added to My Groups when it starts). */
    val groups: List<String>,
    val stations: List<Station>,
    val briefing: List<Section>,
    val debrief: List<Section>,
    val sources: List<Source>,
    val events: List<Event>
) {
    enum class Kind(val label: String) {
        FICTIONAL("Fictional"),
        HISTORICAL("Historical reconstruction")
    }

    data class Operator(val call: String, val grid: String?)

    /** A station in the scenario, with the defaults its messages are heard with. */
    data class Station(
        val call: String,
        val grid: String?,
        /** Who this station is in the story ("Volunteer fire station"). Never a real person's name. */
        val role: String?,
        val hz: Float,
        val snr: Int,
        val speed: Speed
    )

    data class Section(val title: String, val body: String)

    data class Source(val title: String, val url: String?, val note: String?)

    /** JS8 speeds: submode number the engine reports, and the length of one frame in seconds. */
    enum class Speed(val submode: Int, val periodSeconds: Int) {
        NORMAL(0, 15),
        FAST(1, 10),
        TURBO(2, 6),
        SLOW(4, 30);

        val periodMs: Long get() = periodSeconds * 1000L

        companion object {
            fun parse(name: String?): Speed? = when (name?.trim()?.lowercase()) {
                null, "" -> null
                "normal" -> NORMAL
                "fast" -> FAST
                "turbo" -> TURBO
                "slow" -> SLOW
                else -> null
            }
        }
    }

    /** Something that happens [atMs] after the scenario starts. */
    sealed class Event {
        abstract val atMs: Long

        /**
         * A transmission heard off the air: "[from]: [to] [text]", split into JS8 frames by
         * [FrameSplitter] (or one frame verbatim, [raw]). [lostFrames]: 1-based frame numbers
         * that are not heard, to show a fade or a doubled transmission.
         */
        data class Transmission(
            override val atMs: Long,
            val from: String,
            val to: String?,
            val text: String,
            val raw: Boolean,
            /**
             * A JS8 relay: the stations it goes through before [to], in order ("FROM: VIA>TO>text").
             * Empty with [relay] set: a one-hop relay to [to] ("FROM: TO>text"), as a relaying
             * station sends when it passes a message on.
             */
            val via: List<String> = emptyList(),
            val relay: Boolean = via.isNotEmpty(),
            val hz: Float,
            val snr: Int,
            val speed: Speed,
            val lostFrames: Set<Int>
        ) : Event()

        /** A pop-up history note. [pause]: playback waits until the trainee closes it. */
        data class Note(
            override val atMs: Long,
            val title: String,
            val body: String,
            /** Indexes into [Scenario.sources] of what the note cites. */
            val sources: List<Int>,
            val pause: Boolean,
            /** What sort of note: "History", "Lesson" ... (shown above the title), or null. */
            val kind: String? = null
        ) : Event()

        /** The net changes band: the app's dial moves to [dialHz] (as when the operator retunes). */
        data class Tune(override val atMs: Long, val dialHz: Long) : Event()
    }

    /** When the last thing in the scenario happens (its last frame heard, or its last note). */
    val durationMs: Long
        get() = events.maxOfOrNull { e ->
            when (e) {
                is Event.Note, is Event.Tune -> e.atMs
                is Event.Transmission -> e.atMs + FrameSplitter.split(e).size * e.speed.periodMs
            }
        } ?: 0L
}
