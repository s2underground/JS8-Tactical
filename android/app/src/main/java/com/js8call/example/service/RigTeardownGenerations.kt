package com.js8call.example.service

/**
 * Numbers rig teardowns so a start that goes ahead past a stuck one can retire it.
 *
 * Hamlib reaches the radio's port through one process-wide serial bridge. A teardown stuck for
 * longer than the start's wait (a release timing out on a hung port) would otherwise keep going
 * after the new session has registered its own bridge: its PTT retries and its rig close would
 * reach the new session's port, closing it maybe mid-transmission (audit S1, Dec 1). A retired
 * teardown stops retrying and leaves its Hamlib handle unclosed.
 */
internal class RigTeardownGenerations {
    private var begun = 0L
    private var retiredUpTo = 0L

    /** A teardown starts: its number */
    @Synchronized fun begin(): Long = ++begun

    /** A start went ahead without waiting: every teardown begun so far is retired */
    @Synchronized fun retireAll() {
        retiredUpTo = begun
    }

    @Synchronized fun isRetired(gen: Long): Boolean = gen <= retiredUpTo
}
