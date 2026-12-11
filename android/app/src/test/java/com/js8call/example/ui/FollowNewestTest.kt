package com.js8call.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowNewestTest {
    private fun next(following: Boolean, dy: Int, atEnd: Boolean, resting: Boolean = false) =
        FollowNewest.next(following, dy, atEnd, resting)

    @Test
    fun anyScrollUpStopsFollowing() {
        // A mouse wheel or touchpad moves the list without a drag: one notch up is enough (#132).
        assertFalse(next(following = true, dy = -40, atEnd = false))
        // Even a scroll up that ends exactly at the bottom edge isn't a request to follow.
        assertFalse(next(following = true, dy = -1, atEnd = false))
    }

    @Test
    fun theAppsOwnSmoothScrollDownKeepsFollowing() {
        // Halfway through a smooth scroll to the newest row: still following.
        assertTrue(next(following = true, dy = 60, atEnd = false))
    }

    @Test
    fun reachingTheBottomFollowsAgain() {
        assertTrue(next(following = false, dy = 80, atEnd = true))
        assertTrue(next(following = false, dy = 0, atEnd = true, resting = true))
    }

    @Test
    fun scrollingDownWithoutReachingTheBottomStillHoldsThePlace() {
        assertFalse(next(following = false, dy = 80, atEnd = false))
        assertFalse(next(following = false, dy = 0, atEnd = false, resting = true))
    }

    @Test
    fun appJumpsChangeNothing() {
        // scrollToPosition reports no movement (dy = 0) and the list isn't resting from a scroll.
        for (following in listOf(true, false)) {
            for (atEnd in listOf(true, false)) {
                assertEquals(following, next(following, dy = 0, atEnd = atEnd))
            }
        }
    }

    @Test
    fun followAndHoldReportChangesOnce() {
        val changes = mutableListOf<Boolean>()
        val f = FollowNewest { changes += it }
        f.follow()
        f.hold()
        f.hold()
        f.follow()
        assertEquals(listOf(false, true), changes)
        assertTrue(f.following)
        assertFalse(f.userScrolling)
    }
}
