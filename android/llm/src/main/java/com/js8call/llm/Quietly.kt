package com.js8call.llm

/** Runs [block] and drops anything it throws: for best-effort work where a failure changes nothing. */
internal inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}
