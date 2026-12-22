package com.js8call.example.dashboard

import java.security.MessageDigest
import java.util.Base64

/**
 * Answers mesh dashboard requests. Read-only by construction: only GET and HEAD exist, and the
 * only routes are the page's own files and the feed. Nothing here can send, queue, or change a
 * setting. Pure Kotlin, so it is unit-tested and fuzzed without Android.
 *
 * - [assets]: path → file served as is (the page, its script and style).
 * - [feed]: the current feed as JSON, or null while it can't be built (answered 503).
 * - [pin]: the PIN to ask for, or null when anyone on the mesh may look.
 * - [hosts]: Host header values accepted ("10.0.0.5:8380"); a different or missing one is refused,
 *   so a web page loaded from elsewhere can't use DNS tricks to read the feed through a browser on
 *   the mesh.
 */
class DashboardHttp(
    private val assets: Map<String, Asset>,
    private val feed: () -> String?,
    private val pin: () -> String?,
    private val hosts: () -> Set<String>,
    private val guard: PinGuard = PinGuard(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** A file of the page. [maxAgeS]: how long a browser may keep it; 0 for never. */
    class Asset(val contentType: String, val body: ByteArray, val maxAgeS: Int = 0)

    class Response(val status: Int, val headers: List<Pair<String, String>>, val body: ByteArray, val headOnly: Boolean = false) {
        fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

        /** The bytes to write: status line, headers, blank line, then the body unless HEAD. */
        fun encode(): ByteArray {
            val head = StringBuilder("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
            headers.forEach { (k, v) -> head.append(k).append(": ").append(v).append("\r\n") }
            head.append("\r\n")
            val h = head.toString().toByteArray(Charsets.ISO_8859_1)
            return if (headOnly) h else h + body
        }
    }

    fun handle(request: HttpRequest, client: String): Response {
        val head = request.method == "HEAD"
        if (request.method != "GET" && !head) {
            return plain(405, "Read-only: only GET and HEAD.", extra = listOf("Allow" to "GET, HEAD"))
        }
        // Every request must name a host on the list. HTTP/1.0 lets a client leave Host out; a browser
        // always sends it, so a request without one isn't the dashboard page and is refused too.
        val host = request.header("host")?.lowercase() ?: return plain(400, "Host header required.", head)
        if (host !in hosts().map { it.lowercase() }) return plain(421, "Unknown host.", head)

        val asset = assets[request.path]
        val isFeed = request.path == FEED_PATH
        if (asset == null && !isFeed) return plain(404, "Not found.", head)

        pin()?.takeIf { it.isNotEmpty() }?.let { expected ->
            val now = clock()
            val wait = guard.lockedForMs(client, now)
            if (wait > 0) {
                return plain(429, "Too many wrong PINs. Try again later.", head, listOf("Retry-After" to ((wait + 999) / 1000).toString()))
            }
            if (!pinMatches(request.header("authorization"), expected)) {
                // A request with no PIN yet is the browser asking for the prompt, not a guess.
                if (request.header("authorization") != null) guard.fail(client, now)
                return plain(401, "PIN required.", head, listOf("WWW-Authenticate" to REALM))
            }
            guard.succeed(client)
        }

        if (asset != null) {
            val extra = if (asset.contentType.startsWith("text/html")) listOf("Content-Security-Policy" to CSP) else emptyList()
            return Response(200, common(asset.contentType, asset.body.size, asset.maxAgeS) + extra, asset.body, head)
        }
        val json = feed() ?: return plain(503, "The feed isn't ready yet.", head, listOf("Retry-After" to "5"))
        val body = json.toByteArray(Charsets.UTF_8)
        return Response(200, common("application/json; charset=utf-8", body.size), body, head)
    }

    /** The answer to a request that couldn't be parsed (400, 414, 431, 505). */
    fun badRequest(status: Int): Response = plain(status, "Bad request.")

    private fun plain(status: Int, text: String, headOnly: Boolean = false, extra: List<Pair<String, String>> = emptyList()): Response {
        val body = (text + "\n").toByteArray(Charsets.UTF_8)
        return Response(status, common("text/plain; charset=utf-8", body.size) + extra, body, headOnly)
    }

    private fun common(type: String, length: Int, maxAgeS: Int = 0): List<Pair<String, String>> = listOf(
        "Content-Type" to type,
        "Content-Length" to length.toString(),
        "Cache-Control" to if (maxAgeS > 0) "private, max-age=$maxAgeS" else "no-store",
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to "no-referrer",
        "X-Frame-Options" to "DENY",
        "Cross-Origin-Resource-Policy" to "same-origin",
        "Connection" to "close"
    )

    companion object {
        const val FEED_PATH = "/api/v1/feed"
        const val REALM = "Basic realm=\"JS8-Tactical dashboard: any name, the PIN as password\", charset=\"UTF-8\""

        /** Nothing from anywhere but this server; no inline script or style; no framing; no forms. */
        const val CSP = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
            "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

        /** "Basic base64(name:pin)" with the right PIN; the name is ignored. Compared in constant time. */
        fun pinMatches(authorization: String?, expected: String): Boolean {
            if (authorization == null || authorization.length > 512) return false
            val parts = authorization.trim().split(' ', limit = 2)
            if (parts.size != 2 || !parts[0].equals("Basic", ignoreCase = true)) return false
            val decoded = try {
                String(Base64.getDecoder().decode(parts[1].trim()), Charsets.UTF_8)
            } catch (e: IllegalArgumentException) {
                return false
            }
            val given = decoded.substringAfter(':', missingDelimiterValue = "")
            return MessageDigest.isEqual(sha256(given), sha256(expected))
        }

        private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

        fun reason(status: Int): String = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            408 -> "Request Timeout"
            414 -> "URI Too Long"
            421 -> "Misdirected Request"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            503 -> "Service Unavailable"
            505 -> "HTTP Version Not Supported"
            else -> "Error"
        }
    }
}
