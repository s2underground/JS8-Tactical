package com.js8call.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A start past a stuck teardown retires it, and only the teardowns begun before that start (audit S1). */
class RigTeardownGenerationsTest {
    @Test
    fun aTeardownRunsUntilAStartGoesAheadWithoutIt() {
        val g = RigTeardownGenerations()
        val first = g.begin()
        assertFalse(g.isRetired(first))
        g.retireAll()
        assertTrue(g.isRetired(first))
    }

    @Test
    fun theNewSessionsOwnTeardownIsNotRetiredByTheEarlierStart() {
        val g = RigTeardownGenerations()
        val stuck = g.begin()
        g.retireAll()
        val next = g.begin()
        assertTrue(g.isRetired(stuck))
        assertFalse(g.isRetired(next))
    }

    @Test
    fun retiringWithNothingRunningChangesNothingLater() {
        val g = RigTeardownGenerations()
        g.retireAll()
        assertFalse(g.isRetired(g.begin()))
    }
}
