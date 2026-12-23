package com.js8call.example.util

/** Runs [block] and drops anything it throws: for best-effort work where a failure changes nothing. */
inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}
