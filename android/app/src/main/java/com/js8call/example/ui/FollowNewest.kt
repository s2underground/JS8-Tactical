package com.js8call.example.ui

import androidx.recyclerview.widget.RecyclerView

/**
 * Whether a newest-at-the-bottom list keeps showing its newest row as rows arrive.
 *
 * It follows until the user scrolls up, by any means: a finger drag or fling, a mouse wheel or
 * touchpad, the keyboard. Mouse wheels and touchpads (Chromebooks, tablets with a mouse) scroll
 * without a drag, so a list that only watched for drags never noticed them and snapped back to
 * the bottom on the next update (issue #132). Reaching the bottom again follows again.
 *
 * Only scrolling up stops following: the app's own smooth scroll toward the newest row moves down
 * and must not count as the user leaving. Jumps the app makes (scrollToPosition) report no
 * movement and change nothing.
 */
class FollowNewest(private val onChange: (following: Boolean) -> Unit = {}) : RecyclerView.OnScrollListener() {
    var following: Boolean = true
        private set

    /** True from the start of a finger drag until the list comes to rest: don't move it then. */
    var userScrolling: Boolean = false
        private set

    /** Back to following (a newly opened list, or the "Latest" button). */
    fun follow() {
        userScrolling = false
        set(true)
    }

    /** Stop following without a scroll (the app put a particular row in view). */
    fun hold() = set(false)

    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
        if (newState == RecyclerView.SCROLL_STATE_DRAGGING) userScrolling = true
        if (newState == RecyclerView.SCROLL_STATE_IDLE) {
            userScrolling = false
            set(next(following, dy = 0, atEnd = !recyclerView.canScrollVertically(1), resting = true))
        }
    }

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        if (dy != 0) set(next(following, dy, atEnd = !recyclerView.canScrollVertically(1), resting = false))
    }

    private fun set(value: Boolean) {
        if (value != following) {
            following = value
            onChange(value)
        }
    }

    companion object {
        /**
         * The follow state after a scroll of [dy] pixels (negative is up), or after the list came
         * to rest ([resting]), with [atEnd] telling whether the newest row is fully in view.
         */
        fun next(following: Boolean, dy: Int, atEnd: Boolean, resting: Boolean): Boolean = when {
            atEnd && (resting || dy > 0) -> true
            dy < 0 -> false
            else -> following
        }
    }
}
