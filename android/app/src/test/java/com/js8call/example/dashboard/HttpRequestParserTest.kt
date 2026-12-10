package com.js8call.example.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpRequestParserTest {

    private fun parse(s: String): HttpRequestParser.Result {
        val b = s.toByteArray(Charsets.ISO_8859_1)
        val end = HttpRequestParser.headEnd(b, b.size)
        return HttpRequestParser.parse(b, if (end >= 0) end else b.size)
    }

    private fun ok(s: String) = (parse(s) as HttpRequestParser.Result.Ok).request

    private fun bad(s: String) = (parse(s) as HttpRequestParser.Result.Bad).status

    @Test fun aBrowserRequest() {
        val r = ok("GET /api/v1/feed?x=1 HTTP/1.1\r\nHost: 192.0.2.5:8380\r\nAccept: */*\r\nUser-Agent: test\r\n\r\n")
        assertEquals("GET", r.method)
        assertEquals("/api/v1/feed", r.path)
        assertEquals("x=1", r.query)
        assertEquals("192.0.2.5:8380", r.header("Host"))
        assertEquals("*/*", r.header("accept"))
    }

    @Test fun bareNewlinesAndHttp10WithoutHost() {
        val r = ok("HEAD / HTTP/1.0\n\n")
        assertEquals("HEAD", r.method)
        assertEquals(null, r.header("host"))
    }

    @Test fun headEndNeedsTheBlankLine() {
        val b = "GET / HTTP/1.1\r\nHost: a\r\n".toByteArray()
        assertEquals(-1, HttpRequestParser.headEnd(b, b.size))
        val c = "GET / HTTP/1.1\r\nHost: a\r\n\r\nBODY".toByteArray()
        assertEquals(c.size - 4, HttpRequestParser.headEnd(c, c.size))
    }

    @Test fun malformedRequestsAreRefused() {
        assertEquals(400, bad("GET / HTTP/1.1\r\n\r\n")) // 1.1 needs Host
        assertEquals(400, bad("GET  / HTTP/1.1\r\nHost: a\r\n\r\n"))
        assertEquals(400, bad("get / HTTP/1.1\r\nHost: a\r\n\r\n"))
        assertEquals(400, bad("GET http://x/ HTTP/1.1\r\nHost: a\r\n\r\n"))
        assertEquals(400, bad("GET /a\u0001b HTTP/1.1\r\nHost: a\r\n\r\n"))
        assertEquals(400, bad("GET /é HTTP/1.1\r\nHost: a\r\n\r\n"))
        assertEquals(505, bad("GET / HTTP/2.0\r\nHost: a\r\n\r\n"))
        assertEquals(400, bad("GET / FOO\r\nHost: a\r\n\r\n"))
        assertEquals(414, bad("GET /" + "a".repeat(HttpRequestParser.MAX_TARGET_CHARS) + " HTTP/1.1\r\nHost: a\r\n\r\n"))
    }

    @Test fun headerTricksAreRefused() {
        assertEquals(400, bad("GET / HTTP/1.1\r\nHost: a\r\nHost: b\r\n\r\n"))
        assertEquals(400, bad("GET / HTTP/1.1\r\nHost: a\r\nX: 1\r\n  folded\r\n\r\n"))
        assertEquals(400, bad("GET / HTTP/1.1\r\nHost: a\r\nBad Name: 1\r\n\r\n"))
        assertEquals(400, bad("GET / HTTP/1.1\r\nHost: a\r\nX: a\u0000b\r\n\r\n"))
        assertEquals(400, bad("GET / HTTP/1.1\r\nHost: a\r\n: novalue\r\n\r\n"))
        val many = (1..HttpRequestParser.MAX_HEADERS + 1).joinToString("") { "X$it: v\r\n" }
        assertEquals(431, bad("GET / HTTP/1.1\r\nHost: a\r\n$many\r\n"))
    }

    @Test fun anOversizedHeadIsRefused() {
        val b = ByteArray(HttpRequestParser.MAX_HEAD_BYTES + 10) { 'a'.code.toByte() }
        assertEquals(431, (HttpRequestParser.parse(b, b.size) as HttpRequestParser.Result.Bad).status)
    }

    @Test fun repeatedOtherHeadersAreJoined() {
        val r = ok("GET / HTTP/1.1\r\nHost: a\r\nX: 1\r\nX: 2\r\n\r\n")
        assertEquals("1, 2", r.header("x"))
        assertTrue(r.headers.keys.all { it == it.lowercase() })
    }
}
