package com.js8call.example.dashboard

import java.net.InetAddress
import java.net.Socket
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The server over a real socket on 127.0.0.1, and the feed's JSON read back with a real parser. */
@RunWith(RobolectricTestRunner::class)
class DashboardServerTest {

    private val loopback = InetAddress.getByName("127.0.0.1")
    private lateinit var server: DashboardServer
    private var port = 0

    @Before fun start() {
        val http = DashboardHttp(
            assets = mapOf("/" to DashboardHttp.Asset("text/html; charset=utf-8", "<p>hi</p>".toByteArray())),
            feed = { sample().toJson() },
            pin = { null },
            hosts = { setOf("127.0.0.1:$port") }
        )
        server = DashboardServer(http, loopback, 0, readTimeoutMs = 1500)
        assertTrue(server.start())
        port = server.boundPort
    }

    @After fun stop() = server.stop()

    private fun exchange(raw: String): String = Socket(loopback, port).use { s ->
        s.soTimeout = 5000
        s.getOutputStream().write(raw.toByteArray(Charsets.ISO_8859_1))
        s.getOutputStream().flush()
        s.getInputStream().readBytes().toString(Charsets.UTF_8)
    }

    @Test fun servesThePage() {
        val r = exchange("GET / HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n")
        assertTrue(r, r.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue(r.endsWith("<p>hi</p>"))
        assertTrue(r.contains("Connection: close\r\n"))
    }

    @Test fun servesTheFeedAsValidJson() {
        val r = exchange("GET ${DashboardHttp.FEED_PATH} HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n")
        val body = r.substringAfter("\r\n\r\n")
        val j = JSONObject(body)
        assertEquals(1, j.getInt("version"))
        assertEquals("Q1ABC", j.getJSONObject("base").getString("call"))
        val t = j.getJSONArray("traffic")
        assertEquals("<b>\"hi\" & bye \u0001", t.getJSONObject(0).getString("text"))
        assertFalse("raw '<' never appears in the feed", body.contains('<'))
        assertEquals(2, j.getJSONArray("stations").getJSONObject(0).getJSONArray("bands").length())
        assertEquals("Needs", j.getJSONObject("digest").getJSONArray("sections").getJSONObject(0).getString("title"))
    }

    @Test fun refusesWritesAndGarbage() {
        assertTrue(
            exchange(
                "POST ${DashboardHttp.FEED_PATH} HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Length: 2\r\n\r\nhi"
            ).startsWith("HTTP/1.1 405")
        )
        assertTrue(exchange("\u0000\u0001garbage\r\n\r\n").startsWith("HTTP/1.1 400"))
        // Exactly what the server reads before giving up, so nothing is left unread (no reset).
        val start = "GET / HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nX: "
        val big = start + "a".repeat(HttpRequestParser.MAX_HEAD_BYTES - start.length)
        assertTrue(exchange(big).startsWith("HTTP/1.1 431"))
    }

    @Test fun aSilentClientIsDropped() {
        Socket(loopback, port).use { s ->
            s.soTimeout = 5000
            val t0 = System.currentTimeMillis()
            assertEquals(-1, s.getInputStream().read())
            assertTrue(System.currentTimeMillis() - t0 < 4500)
        }
        // And the server still answers afterwards.
        assertTrue(exchange("GET / HTTP/1.0\r\nHost: 127.0.0.1:$port\r\n\r\n").startsWith("HTTP/1.1 200"))
    }

    @Test fun anHttp10RequestWithoutHostIsRefused() {
        assertTrue(exchange("GET ${DashboardHttp.FEED_PATH} HTTP/1.0\r\n\r\n").startsWith("HTTP/1.1 400"))
    }

    @Test fun aSecondStartOnTheSamePortFailsCleanly() {
        val other = DashboardServer(DashboardHttp(emptyMap(), { null }, { null }, { emptySet() }), loopback, port)
        assertFalse(other.start())
    }

    private fun sample() = DashboardData(
        generatedMs = 1_000L,
        baseCall = "Q1ABC",
        baseGrid = "FN31",
        baseLat = 41.5,
        baseLon = -73.0,
        band = "40m",
        traffic = listOf(
            DashboardData.Item("m1", 900L, "Q2ABC", "@GHOSTNET", "<b>\"hi\" & bye \u0001", -12, false, true, 0, false),
            DashboardData.Item("s1", 800L, "Q1ABC", "Q2ABC", "SNR -10", null, true, true, 0, false)
        ),
        digest = DashboardData.DigestView(
            "1 needs help",
            "RED",
            "last 24 h",
            listOf(
                DashboardData.SectionView(
                    "Needs",
                    "RED",
                    "Nothing",
                    listOf(DashboardData.LineView("Q2ABC: NEED WATER", "2 h ago", "AMBER"))
                )
            )
        ),
        stations = listOf(
            DashboardData.StationView("Q2ABC", "FN42", 42.5, -71.0, 900L, -12, approx = false, worked = true, bands = listOf("40m", "20m"))
        ),
        links = listOf(DashboardData.LinkView("Q2ABC", "Q3XYZ", -15, true, 700L))
    )
}
