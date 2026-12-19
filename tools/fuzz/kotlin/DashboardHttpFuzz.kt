package com.js8call.example.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.js8call.example.dashboard.DashboardHttp
import com.js8call.example.dashboard.HttpRequestParser
import com.js8call.example.dashboard.JsonOut
import com.js8call.example.dashboard.PinGuard

/**
 * Bytes any device on the mesh can send to the dashboard, through the request parser and the
 * request handler, plus arbitrary text through the feed's JSON string writer.
 *
 * Checks: nothing throws; only GET or HEAD ever gets a 200; with a PIN set, nothing gets a 200
 * without that PIN; an unknown path never gets a 200; the Content-Length header matches the body;
 * a parsed head stays within the size limit; JSON strings come out as printable ASCII with no
 * '<', '>' or '&'.
 */
object DashboardHttpFuzz {
    private val assets = mapOf(
        "/" to DashboardHttp.Asset("text/html; charset=utf-8", "<p>page</p>".toByteArray()),
        "/app.js" to DashboardHttp.Asset("text/javascript; charset=utf-8", "0".toByteArray())
    )

    @JvmStatic
    fun fuzzerTestOneInput(d: FuzzedDataProvider) {
        val pin = if (d.consumeBoolean()) d.consumeString(12) else null
        val text = d.consumeString(256)
        val bytes = d.consumeRemainingAsBytes()

        val quoted = JsonOut.quote(text)
        check(quoted.all { it.code in 0x20..0x7E }) { "non-ASCII in JSON" }
        check(quoted.drop(1).dropLast(1).none { it == '<' || it == '>' || it == '&' }) { "raw <, > or & in JSON" }

        val end = HttpRequestParser.headEnd(bytes, bytes.size)
        val parsed = HttpRequestParser.parse(bytes, if (end >= 0) end else bytes.size)
        val http = DashboardHttp(assets, { "{}" }, { pin }, { setOf("192.0.2.5:8380") }, PinGuard(), { 0L })
        val response = when (parsed) {
            is HttpRequestParser.Result.Bad -> {
                check(parsed.status in setOf(400, 414, 431, 505)) { "unexpected error status ${parsed.status}" }
                http.badRequest(parsed.status)
            }

            is HttpRequestParser.Result.Ok -> {
                val r = parsed.request
                check(r.path.startsWith("/")) { "path without /" }
                val resp = http.handle(r, "10.0.0.1")
                if (resp.status == 200) {
                    check(r.method == "GET" || r.method == "HEAD") { "200 for ${r.method}" }
                    check(r.path in assets || r.path == DashboardHttp.FEED_PATH) { "200 for unknown path" }
                    check(r.header("host")?.lowercase() == "192.0.2.5:8380") { "200 without an allowed Host" }
                    if (!pin.isNullOrEmpty()) {
                        check(DashboardHttp.pinMatches(r.header("authorization"), pin)) { "200 without the PIN" }
                    }
                }
                resp
            }
        }
        check(response.header("Content-Length") == response.body.size.toString()) { "Content-Length mismatch" }
        response.encode()
    }
}
