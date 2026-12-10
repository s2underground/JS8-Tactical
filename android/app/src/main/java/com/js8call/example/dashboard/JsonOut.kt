package com.js8call.example.dashboard

/**
 * A small JSON writer for the dashboard feed. Text from the air can hold anything, so every string
 * is written as plain ASCII: quotes, backslashes, control characters, '<', '>', '&' and everything
 * outside printable ASCII become \u escapes. The output is valid JSON and can never close a script
 * or HTML context even if a page ever embedded it.
 *
 * Use: beginObject().name("a").value(1).name("b").beginArray().value("x").endArray().endObject().
 */
class JsonOut {
    private val sb = StringBuilder()

    /** One flag per open object/array: true until its first member is written. */
    private val first = ArrayList<Boolean>()

    /** A member name was just written: its value takes no comma. */
    private var afterName = false

    private fun sep() {
        if (afterName) {
            afterName = false
            return
        }
        if (first.isEmpty()) return
        val last = first.size - 1
        if (first[last]) first[last] = false else sb.append(',')
    }

    fun beginObject(): JsonOut = apply {
        sep()
        sb.append('{')
        first += true
    }

    fun endObject(): JsonOut = apply {
        first.removeAt(first.size - 1)
        sb.append('}')
    }

    fun beginArray(): JsonOut = apply {
        sep()
        sb.append('[')
        first += true
    }

    fun endArray(): JsonOut = apply {
        first.removeAt(first.size - 1)
        sb.append(']')
    }

    fun name(n: String): JsonOut = apply {
        sep()
        string(sb, n)
        sb.append(':')
        afterName = true
    }

    fun value(s: String?): JsonOut = apply {
        sep()
        if (s == null) sb.append("null") else string(sb, s)
    }

    fun value(n: Long?): JsonOut = apply {
        sep()
        sb.append(n?.toString() ?: "null")
    }

    fun value(n: Int?): JsonOut = value(n?.toLong())

    fun value(b: Boolean): JsonOut = apply {
        sep()
        sb.append(if (b) "true" else "false")
    }

    /** A number with at most 5 decimals (about 1 m of latitude); NaN and infinity become null. */
    fun value(d: Double?): JsonOut = apply {
        sep()
        if (d == null || d.isNaN() || d.isInfinite()) {
            sb.append("null")
        } else {
            val s = String.format(java.util.Locale.ROOT, "%.5f", d).trimEnd('0').trimEnd('.')
            sb.append(if (s == "-0") "0" else s)
        }
    }

    override fun toString(): String = sb.toString()

    companion object {
        private const val HEX = "0123456789abcdef"

        fun string(sb: StringBuilder, s: String) {
            sb.append('"')
            for (c in s) {
                when {
                    c == '"' -> sb.append("\\\"")

                    c == '\\' -> sb.append("\\\\")

                    c == '\n' -> sb.append("\\n")

                    c == '\t' -> sb.append("\\t")

                    c.code in 0x20..0x7E && c != '<' && c != '>' && c != '&' -> sb.append(c)

                    else -> {
                        val v = c.code
                        sb.append("\\u").append(HEX[v shr 12 and 0xF]).append(HEX[v shr 8 and 0xF])
                            .append(HEX[v shr 4 and 0xF]).append(HEX[v and 0xF])
                    }
                }
            }
            sb.append('"')
        }

        fun quote(s: String): String = StringBuilder(s.length + 2).also { string(it, s) }.toString()
    }
}
