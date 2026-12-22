package com.js8call.example.dashboard

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The dashboard page as shipped: its files fit together, and fit the rules it is served under. */
@RunWith(RobolectricTestRunner::class)
class DashboardAssetsTest {

    private val dir = listOf(File("src/main/assets/dashboard"), File("app/src/main/assets/dashboard")).first { it.isDirectory }
    private val assets = DashboardAssets.load { File(dir, it).readBytes() }
    private fun text(path: String) = String(assets.getValue(path).body, Charsets.UTF_8)
    private val page = text("/")
    private val scripts = listOf("/app.js", "/map.js")

    @Test fun everyFileInTheFolderIsServed() {
        assertEquals(dir.list()!!.size, assets.size)
    }

    @Test fun everyFileThePageAsksForIsServed() {
        val wanted = Regex("""(?:src|href)="(/[^"]*)"""").findAll(page).map { it.groupValues[1] }.toList() +
            scripts.flatMap { s -> Regex("""'(/[a-z0-9./]+)'""").findAll(text(s)).map { it.groupValues[1] } }
        assertTrue(wanted.containsAll(listOf("/app.js", "/map.js", "/style.css", "/map.json", DashboardHttp.FEED_PATH)))
        wanted.forEach { assertTrue(it, it in assets || it == DashboardHttp.FEED_PATH) }
    }

    @Test fun onlyTheOutlinesAreKeptByTheBrowser() {
        assertEquals(setOf("/map.json"), assets.filterValues { it.maxAgeS > 0 }.keys)
    }

    @Test fun everyElementTheScriptsUseIsOnThePage() {
        val ids = Regex("""id="([^"]+)"""").findAll(page).map { it.groupValues[1] }.toList()
        assertEquals("ids are unique", ids.size, ids.toSet().size)
        scripts.forEach { s ->
            Regex("""\$\('([^']+)'\)""").findAll(text(s)).forEach { assertTrue("$s: ${it.groupValues[1]}", it.groupValues[1] in ids) }
        }
        // "#map" picks a view; an element of that name would make the browser scroll to it as well.
        listOf("traffic", "digest", "map").forEach { assertFalse(it, it in ids) }
    }

    /** The Content-Security-Policy would block these anyway: then the page would be broken, not unsafe. */
    @Test fun nothingInlineNothingFromElsewhereNoMarkupFromTheFeed() {
        assertFalse(Regex("""\s(style|on[a-z]+)=""").containsMatchIn(page))
        assertFalse(Regex("""<script(?![^>]*\ssrc=)""").containsMatchIn(page))
        listOf("/", "/style.css", "/app.js", "/map.js").forEach { assertFalse(it, Regex("""https?://""").containsMatchIn(text(it))) }
        val risky = Regex("""innerHTML|outerHTML|insertAdjacentHTML|document\.write|\beval\b|new Function""")
        scripts.forEach { assertFalse(it, risky.containsMatchIn(text(it))) }
        assertFalse("read-only", scripts.any { Regex("""method\s*:""").containsMatchIn(text(it)) })
    }

    @Test fun theOutlinesAreWholeAndSmall() {
        val bytes = assets.getValue("/map.json").body
        assertTrue("${bytes.size} bytes is a lot to fetch over a mesh", bytes.size < 320_000)
        val m = JSONObject(String(bytes))
        assertEquals(1, m.getInt("version"))
        val scale = m.getInt("scale")
        val arcs = m.getJSONArray("arcs")
        for (i in 0 until arcs.length()) {
            val a = arcs.getJSONArray(i)
            assertEquals(0, a.length() % 2)
            var lon = 0
            var lat = 0
            for (k in 0 until a.length() step 2) {
                lon += a.getInt(k)
                lat += a.getInt(k + 1)
                assertTrue("arc $i", lon in -180 * scale..180 * scale && lat in -90 * scale..90 * scale)
            }
        }
        fun ends(n: Int): Pair<List<Int>, List<Int>> {
            val a = arcs.getJSONArray(if (n >= 0) n else -1 - n)
            val first = listOf(a.getInt(0), a.getInt(1))
            val last = listOf((0 until a.length() step 2).sumOf { a.getInt(it) }, (1 until a.length() step 2).sumOf { a.getInt(it) })
            return if (n >= 0) first to last else last to first
        }
        fun JSONArray.ints() = List(length()) { getInt(it) }
        for (kind in listOf("land", "lakes")) {
            val rings = m.getJSONArray(kind)
            assertTrue(kind, rings.length() > 100)
            for (r in 0 until rings.length()) {
                val ring = rings.getJSONArray(r).ints().map(::ends)
                ring.forEachIndexed { i, e -> assertEquals("$kind $r joins up", e.second, ring[(i + 1) % ring.size].first) }
            }
        }
        assertTrue(m.getJSONArray("states").ints().all { it in 0 until arcs.length() })
    }
}
