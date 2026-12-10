package com.js8call.example.dashboard

/** A request to the mesh dashboard: only what the server looks at. Header names are lower case. */
data class HttpRequest(val method: String, val path: String, val query: String, val version: String, val headers: Map<String, String>) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/**
 * Reads the head of an HTTP/1.x request (request line and headers) from bytes a client on the
 * mesh sent. Anyone on the network can send anything, so every limit is checked here: the head
 * size, the number and shape of headers, the target, the version. A request body is never read.
 */
object HttpRequestParser {
    const val MAX_HEAD_BYTES = 8 * 1024
    const val MAX_TARGET_CHARS = 2048
    const val MAX_HEADERS = 64

    sealed class Result {
        data class Ok(val request: HttpRequest) : Result()

        /** Answer with this status and close: 400, 414, 431 or 505. */
        data class Bad(val status: Int) : Result()
    }

    private val METHOD = Regex("[A-Z]{1,16}")
    private val VERSION = Regex("HTTP/1\\.[01]")
    private val TOKEN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}")

    /** Index just past the blank line that ends the head in [buf] (first [len] bytes), or -1. */
    fun headEnd(buf: ByteArray, len: Int): Int {
        var i = 0
        while (i < len) {
            if (buf[i] == '\n'.code.toByte()) {
                // "\n\n" or "\n\r\n"
                if (i + 1 < len && buf[i + 1] == '\n'.code.toByte()) return i + 2
                if (i + 2 < len && buf[i + 1] == '\r'.code.toByte() && buf[i + 2] == '\n'.code.toByte()) return i + 3
            }
            i++
        }
        return -1
    }

    /** Parses the head in the first [len] bytes of [buf] (everything up to and including the blank line). */
    fun parse(buf: ByteArray, len: Int): Result {
        if (len > MAX_HEAD_BYTES) return Result.Bad(431)
        // ISO-8859-1 maps every byte to one char, so nothing is lost or invented while checking.
        val text = String(buf, 0, len.coerceIn(0, buf.size), Charsets.ISO_8859_1)
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        if (lines.isEmpty()) return Result.Bad(400)
        val parts = lines[0].split(' ')
        if (parts.size != 3) return Result.Bad(400)
        val (method, target, version) = parts
        if (!METHOD.matches(method)) return Result.Bad(400)
        if (target.length > MAX_TARGET_CHARS) return Result.Bad(414)
        if (!target.startsWith("/") || target.any { it.code <= 0x20 || it.code >= 0x7F }) return Result.Bad(400)
        if (!VERSION.matches(version)) return Result.Bad(if (version.startsWith("HTTP/")) 505 else 400)

        val headers = LinkedHashMap<String, String>()
        var count = 0
        for (line in lines.drop(1)) {
            if (line.isEmpty()) break
            // Folded continuation lines are obsolete and a classic smuggling trick.
            if (line[0] == ' ' || line[0] == '\t') return Result.Bad(400)
            if (++count > MAX_HEADERS) return Result.Bad(431)
            val colon = line.indexOf(':')
            if (colon <= 0) return Result.Bad(400)
            val name = line.substring(0, colon)
            if (!TOKEN.matches(name)) return Result.Bad(400)
            val value = line.substring(colon + 1).trim(' ', '\t')
            if (value.any { (it.code < 0x20 && it != '\t') || it.code == 0x7F }) return Result.Bad(400)
            val key = name.lowercase()
            // Two Host headers could point checks and routing at different hosts.
            if (key == "host" && key in headers) return Result.Bad(400)
            headers[key] = headers[key]?.let { "$it, $value" } ?: value
        }
        if (version == "HTTP/1.1" && "host" !in headers) return Result.Bad(400)
        val q = target.indexOf('?')
        val path = if (q >= 0) target.substring(0, q) else target
        val query = if (q >= 0) target.substring(q + 1) else ""
        return Result.Ok(HttpRequest(method, path, query, version, headers))
    }
}
