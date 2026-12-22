package com.js8call.example.dashboard

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardHttpTest {

    private var now = 1_000_000L
    private var pin: String? = null
    private var feed: String? = """{"version":1}"""
    private val host = "192.0.2.5:8380"

    private val http = DashboardHttp(
        assets = mapOf(
            "/" to DashboardHttp.Asset("text/html; charset=utf-8", "<html></html>".toByteArray()),
            "/app.js" to DashboardHttp.Asset("text/javascript; charset=utf-8", "1".toByteArray())
        ),
        feed = { feed },
        pin = { pin },
        hosts = { setOf(host) },
        guard = PinGuard(perClient = 3, overall = 10, windowMs = 60_000),
        clock = { now }
    )

    private fun req(method: String = "GET", path: String = "/", headers: Map<String, String> = mapOf("host" to host)) =
        HttpRequest(method, path, "", "HTTP/1.1", headers)

    private fun basic(p: String) = "Basic " + Base64.getEncoder().encodeToString("anyone:$p".toByteArray())

    @Test fun servesThePageAndTheFeed() {
        val page = http.handle(req(), "10.0.0.9")
        assertEquals(200, page.status)
        assertEquals(DashboardHttp.CSP, page.header("Content-Security-Policy"))
        assertEquals("nosniff", page.header("X-Content-Type-Options"))
        assertEquals("no-store", page.header("Cache-Control"))
        val f = http.handle(req(path = DashboardHttp.FEED_PATH), "10.0.0.9")
        assertEquals(200, f.status)
        assertEquals("""{"version":1}""", String(f.body))
        assertTrue(f.header("Content-Type")!!.startsWith("application/json"))
        assertNull("no CORS: other origins can't read the feed", f.header("Access-Control-Allow-Origin"))
    }

    @Test fun onlyAFileThatSaysSoMayBeKept() {
        val server = DashboardHttp(
            assets = mapOf("/map.json" to DashboardHttp.Asset("application/json; charset=utf-8", "{}".toByteArray(), maxAgeS = 60)),
            feed = { feed },
            pin = { pin },
            hosts = { setOf(host) }
        )
        assertEquals("private, max-age=60", server.handle(req(path = "/map.json"), "x").header("Cache-Control"))
        assertEquals("no-store", server.handle(req(path = DashboardHttp.FEED_PATH), "x").header("Cache-Control"))
        // Behind the PIN like everything else, and the refusal isn't kept.
        pin = "2468"
        val refused = server.handle(req(path = "/map.json"), "x")
        assertEquals(401, refused.status)
        assertEquals("no-store", refused.header("Cache-Control"))
    }

    @Test fun onlyGetAndHeadExist() {
        for (m in listOf("POST", "PUT", "DELETE", "PATCH", "OPTIONS", "CONNECT", "TRACE")) {
            val r = http.handle(req(method = m, path = DashboardHttp.FEED_PATH), "10.0.0.9")
            assertEquals(m, 405, r.status)
            assertEquals("GET, HEAD", r.header("Allow"))
        }
        val head = http.handle(req(method = "HEAD"), "10.0.0.9")
        assertEquals(200, head.status)
        val bytes = String(head.encode(), Charsets.ISO_8859_1)
        assertTrue(bytes.endsWith("\r\n\r\n"))
        assertEquals("13", head.header("Content-Length"))
    }

    @Test fun unknownPathsAndHostsAreRefused() {
        assertEquals(404, http.handle(req(path = "/settings"), "x").status)
        assertEquals(404, http.handle(req(path = "/../app.js"), "x").status)
        assertEquals(421, http.handle(req(headers = mapOf("host" to "evil.example:8380")), "x").status)
        assertEquals(200, http.handle(req(headers = mapOf("host" to host.uppercase())), "x").status)
        // HTTP/1.0 lets a client leave Host out; that mustn't get past the host check.
        assertEquals(400, http.handle(HttpRequest("GET", DashboardHttp.FEED_PATH, "", "HTTP/1.0", emptyMap()), "x").status)
        assertEquals(400, http.handle(req(headers = emptyMap()), "x").status)
    }

    @Test fun feedNotReadyIs503() {
        feed = null
        assertEquals(503, http.handle(req(path = DashboardHttp.FEED_PATH), "x").status)
    }

    @Test fun pinProtection() {
        pin = "4821"
        val ask = http.handle(req(), "10.0.0.9")
        assertEquals(401, ask.status)
        assertNotNull(ask.header("WWW-Authenticate"))
        assertFalse("nothing leaks with the 401", String(ask.body).contains("html"))
        val good = http.handle(req(headers = mapOf("host" to host, "authorization" to basic("4821"))), "10.0.0.9")
        assertEquals(200, good.status)
        val feedOk = http.handle(
            req(path = DashboardHttp.FEED_PATH, headers = mapOf("host" to host, "authorization" to basic("4821"))),
            "10.0.0.9"
        )
        assertEquals(200, feedOk.status)
    }

    @Test fun wrongPinsLockOneAddress() {
        pin = "4821"
        repeat(3) {
            val r = http.handle(req(headers = mapOf("host" to host, "authorization" to basic("000$it"))), "10.0.0.9")
            assertEquals(401, r.status)
        }
        // Locked now, even with the right PIN.
        val locked = http.handle(req(headers = mapOf("host" to host, "authorization" to basic("4821"))), "10.0.0.9")
        assertEquals(429, locked.status)
        assertEquals("60", locked.header("Retry-After"))
        // Another address isn't.
        assertEquals(200, http.handle(req(headers = mapOf("host" to host, "authorization" to basic("4821"))), "10.0.0.7").status)
        now += 60_000
        assertEquals(200, http.handle(req(headers = mapOf("host" to host, "authorization" to basic("4821"))), "10.0.0.9").status)
    }

    @Test fun theFirstPromptIsNotCountedAsAGuess() {
        pin = "4821"
        repeat(10) { assertEquals(401, http.handle(req(), "10.0.0.9").status) }
        assertEquals(200, http.handle(req(headers = mapOf("host" to host, "authorization" to basic("4821"))), "10.0.0.9").status)
    }

    @Test fun pinParsing() {
        assertTrue(DashboardHttp.pinMatches(basic("1234"), "1234"))
        assertTrue(DashboardHttp.pinMatches("basic " + Base64.getEncoder().encodeToString(":1234".toByteArray()), "1234"))
        assertFalse(DashboardHttp.pinMatches(basic("12345"), "1234"))
        assertFalse(DashboardHttp.pinMatches(null, "1234"))
        assertFalse(DashboardHttp.pinMatches("Bearer 1234", "1234"))
        assertFalse(DashboardHttp.pinMatches("Basic !!!notbase64", "1234"))
        assertFalse(DashboardHttp.pinMatches("Basic " + Base64.getEncoder().encodeToString("1234".toByteArray()), "1234"))
        assertFalse(DashboardHttp.pinMatches("Basic " + "A".repeat(600), "1234"))
    }

    @Test fun badRequestsAnswerPlainText() {
        val r = http.badRequest(431)
        assertEquals(431, r.status)
        assertTrue(String(r.encode(), Charsets.ISO_8859_1).startsWith("HTTP/1.1 431 Request Header Fields Too Large\r\n"))
    }
}
