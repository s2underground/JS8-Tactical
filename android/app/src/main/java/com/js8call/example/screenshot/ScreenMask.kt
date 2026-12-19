package com.js8call.example.screenshot

import com.js8call.example.util.CallsignValidator
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What "Sanitized for screenshots" shows in place of callsigns and grid locators: pure text
 * work, no Android, so it can be tested on its own.
 *
 * - Every callsign becomes a made-up one with the Q prefix (no country is issued Q calls, so an
 *   alias can never be someone's real call). The same station always gets the same alias: it
 *   comes from an HMAC of the callsign under [key], a random key kept on the device, so aliases
 *   stay the same from one recording to the next but cannot be worked back to the real calls
 *   without the key. Prefixes and suffixes ("/P", "/M") are kept.
 * - Every grid locator becomes "XX00" (with "xx" and "00" for the finer pairs): a field past R
 *   is not a real square, so it reads as hidden rather than as somewhere else. MGRS references
 *   and latitude/longitude pairs in reports are hidden the same way ("00X XX 00 00").
 *
 * Every replacement has exactly the length of what it replaces, so text keeps its layout, and
 * styled or clickable text keeps its spans where they were.
 *
 * Thread-safe: [ScreenshotMode.text] calls [mask] from the main thread and from the engine
 * service (notifications) at once. [mask] keeps no state of its own; the only shared state is
 * the alias tables and the [Mac], which keeps state between calls. A station already seen is
 * looked up without locking; a new one is worked out under [lock], which guards [owners] and
 * [mac] and is the only place [aliases] is written.
 */
class ScreenMask(key: ByteArray) {
    private val lock = Any()

    // Guarded by [lock].
    private val mac = Mac.getInstance(HMAC).apply { init(SecretKeySpec(key, HMAC)) }

    // Read anywhere, written only under [lock].
    private val aliases = ConcurrentHashMap<String, String>()

    // Guarded by [lock]: alias -> the callsign it was given to.
    private val owners = HashMap<String, String>()

    /**
     * The characters of [text] with every callsign and grid replaced, or null when nothing in it
     * needs replacing (the common case, which allocates nothing).
     */
    fun mask(text: CharSequence): CharArray? {
        var out: CharArray? = null
        var i = 0
        val n = text.length
        while (i < n) {
            if (!isTokenChar(text[i])) {
                i++
                continue
            }
            val start = i
            while (i < n && isTokenChar(text[i])) i++
            val replacement = replacementFor(text.subSequence(start, i).toString()) ?: continue
            if (replacement.length != i - start) continue
            val chars = out ?: CharArray(n) { text[it] }.also { out = it }
            replacement.toCharArray(chars, start)
        }
        // Positions written out in a report: MGRS references and latitude/longitude pairs.
        for (pattern in POSITIONS) {
            for (match in pattern.findAll(text)) {
                val chars = out ?: CharArray(n) { text[it] }.also { out = it }
                for (k in match.range) {
                    when {
                        chars[k].isDigit() -> chars[k] = '0'
                        chars[k].isLetter() -> chars[k] = 'X'
                    }
                }
            }
        }
        return out
    }

    /** [text] with every callsign and grid replaced. */
    fun maskString(text: String): String = mask(text)?.let { String(it) } ?: text

    /** The alias for one callsign without prefix or suffix ([CallsignValidator.isBaseCallsign]). */
    fun alias(base: String): String {
        aliases[base]?.let { return it }
        synchronized(lock) {
            // Another thread may have given this station its alias while this one waited.
            aliases[base]?.let { return it }
            var attempt = 0
            var candidate: String
            do {
                candidate = candidate(base, attempt++)
            } while (owners[candidate].let { it != null && it != base } && attempt < MAX_ATTEMPTS)
            owners[candidate] = base
            aliases[base] = candidate
            return candidate
        }
    }

    private fun replacementFor(token: String): String? {
        if (GRID.matches(token)) return maskGrid(token)
        if (!CALL_CHARS.matches(token) || token in NOT_CALLSIGNS || NOT_CALLSIGN_PREFIXES.any { token.startsWith(it) }) return null
        if (!CallsignValidator.isAmateurCallsign(token)) return null
        val parts = token.split('/')
        if (parts.none { CallsignValidator.isBaseCallsign(it) }) return null
        return parts.joinToString("/") { if (CallsignValidator.isBaseCallsign(it)) alias(it) else it }
    }

    /**
     * A Q callsign as long as [base]: "Q" + digit + letters, with one or two more letters after the
     * Q for 7 and 8 characters, and a leading digit for the rare 9-character call.
     */
    private fun candidate(base: String, attempt: Int): String {
        val hash = synchronized(lock) { mac.doFinal("$attempt:$base".toByteArray(Charsets.UTF_8)) }
        var next = 0
        fun letter() = 'A' + (hash[next++].toInt() and 0xFF) % 26
        fun digit() = '0' + (hash[next++].toInt() and 0xFF) % 10
        val n = base.length
        return buildString {
            if (n >= 9) append(digit())
            append('Q')
            repeat((n - 6).coerceIn(0, 2)) { append(letter()) }
            append(digit())
            repeat(if (n >= 7) 4 else n - 2) { append(letter()) }
        }
    }

    private fun maskGrid(grid: String): String = buildString {
        grid.forEachIndexed { i, c ->
            append(
                when {
                    c.isDigit() -> '0'
                    i in 4..5 && c.isLowerCase() -> 'x'
                    else -> 'X'
                }
            )
        }
    }

    companion object {
        private const val HMAC = "HmacSHA256"
        private const val MAX_ATTEMPTS = 64

        /** Callsigns, grids and the words around them: letters, digits and the "/" of "Q1ABC/P". */
        private fun isTokenChar(c: Char) = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '/'

        private val CALL_CHARS = Regex("[A-Z0-9/]+")

        /** A Maidenhead locator: field (upper case), square, and optional subsquare and extended square. */
        private val GRID = Regex("[A-R]{2}[0-9]{2}(?:[A-Xa-x]{2}(?:[0-9]{2})?)?")

        /**
         * An MGRS reference (zone, band, 100 km square, easting and northing: "16S FD 64 32") and a
         * decimal latitude, longitude pair ("36.16, -86.78").
         */
        private val POSITIONS = listOf(
            Regex("(?<![A-Za-z0-9])\\d{1,2}[C-HJ-NP-X] ?[A-HJ-NP-Z]{2} ?(?:\\d{1,5} \\d{1,5}|\\d{2,10})(?![A-Za-z0-9])"),
            Regex("(?<![\\w.])[-+]?\\d{1,2}\\.\\d{2,}\\s*[,;/ ]\\s*[-+]?\\d{1,3}\\.\\d{2,}(?![\\w])")
        )

        /** Names with a callsign's shape that the app shows: modes, codecs and protocol words. */
        private val NOT_CALLSIGNS = setOf(
            "A2DP",
            "C2C",
            "R2C",
            "D2R",
            "V4L",
            "RG8X",
            "FT8CN"
        )
        private val NOT_CALLSIGN_PREFIXES = listOf("JS8", "FT8", "FT4")
    }
}
