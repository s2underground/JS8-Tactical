package com.js8call.example.wwv

/**
 * A WWV / CHU clock sync in progress, as the receiver service runs it and the screen shows it. Only
 * exists from Start until the operator closes the result; null otherwise.
 */
data class WwvSyncState(
    val phase: Phase,
    /** Where the app tuned the radio; 0 when the operator tuned it by hand. */
    val frequencyHz: Long,
    val family: WwvFamily,
    /** The dial frequency to go back to afterwards (0 if unknown). */
    val restoreDialHz: Long,
    val progress: WwvListener.Progress? = null,
    val result: WwvResult? = null,
    val failure: String? = null,
    /** The app is putting the radio back. */
    val restoring: Boolean = false,
    /** The app couldn't put the radio back: the operator has to, before anything is sent. */
    val restoreFailed: Boolean = false,
    /** The radio wouldn't tune to the station, so it never moved. */
    val tuneFailed: Boolean = false
) {
    enum class Phase { TUNING, LISTENING, DONE, FAILED }

    val tunedByApp: Boolean get() = frequencyHz > 0
    val listening: Boolean get() = phase == Phase.TUNING || phase == Phase.LISTENING

    /**
     * Sends (heartbeats and automatic replies included) wait while listening, while the radio is
     * being put back, and, when the radio was tuned by hand or couldn't be put back, until the
     * operator says it is back on the working frequency.
     */
    val holdsTx: Boolean get() = listening || restoring || restoreFailed || !tunedByApp
}
