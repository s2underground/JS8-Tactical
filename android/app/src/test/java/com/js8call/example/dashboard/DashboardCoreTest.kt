package com.js8call.example.dashboard

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardCoreTest {

    @Test fun jsonEscapesEverythingRisky() {
        val s = JsonOut.quote("a\"b\\c\n\t\u0000<script>& é")
        assertEquals("\"a\\\"b\\\\c\\n\\t\\u0000\\u003cscript\\u003e\\u0026\\u2028\\u00e9\"", s)
        assertTrue(s.all { it.code in 0x20..0x7E })
    }

    @Test fun jsonStructure() {
        val j = JsonOut().beginObject()
            .name("a").value(1)
            .name("b").beginArray().value("x").value(null as String?).value(true).endArray()
            .name("c").beginObject().name("d").value(1.5).name("e").value(Double.NaN).endObject()
            .name("f").value(-0.000001)
            .endObject()
        assertEquals("""{"a":1,"b":["x",null,true],"c":{"d":1.5,"e":null},"f":0}""", j.toString())
    }

    @Test fun pinGuardOverallLimit() {
        val g = PinGuard(perClient = 5, overall = 4, windowMs = 1000)
        g.fail("a", 0)
        g.fail("b", 1)
        g.fail("c", 2)
        assertEquals(0, g.lockedForMs("d", 3))
        g.fail("d", 3)
        assertEquals(1000, g.lockedForMs("e", 3))
        assertEquals(0, g.lockedForMs("e", 1003))
    }

    @Test fun pinGuardOldFailuresExpire() {
        val g = PinGuard(perClient = 3, overall = 100, windowMs = 1000)
        g.fail("a", 0)
        g.fail("a", 500)
        g.fail("a", 1600) // the first two are older than the window
        assertEquals(0, g.lockedForMs("a", 1600))
        g.fail("a", 1700)
        g.fail("a", 1800)
        assertEquals(1000, g.lockedForMs("a", 1800))
        g.succeed("a")
        assertEquals(0, g.lockedForMs("a", 1800))
    }

    @Test fun pinGuardTableIsBounded() {
        val g = PinGuard(perClient = 2, overall = 100_000, windowMs = 1000, maxClients = 10)
        repeat(1000) { g.fail("10.0.${it / 256}.${it % 256}", 0) }
        assertEquals(0, g.lockedForMs("10.0.0.0", 0))
    }

    private fun addr(s: String) = InetAddress.getByName(s)

    @Test fun meshAddressPrefersPrivateWifiAndNeverCellularOrVpn() {
        val c = listOf(
            MeshAddress.Candidate(addr("100.64.1.2"), wifi = false, ethernet = false, cellular = true, vpn = false),
            MeshAddress.Candidate(addr("10.8.0.2"), wifi = true, ethernet = false, cellular = false, vpn = true),
            MeshAddress.Candidate(addr("fe80::1"), wifi = true, ethernet = false, cellular = false, vpn = false),
            MeshAddress.Candidate(addr("169.254.3.4"), wifi = true, ethernet = false, cellular = false, vpn = false),
            MeshAddress.Candidate(addr("10.41.0.7"), wifi = true, ethernet = false, cellular = false, vpn = false)
        )
        assertEquals(addr("10.41.0.7"), MeshAddress.choose(c))
        assertEquals(addr("169.254.3.4"), MeshAddress.choose(c.dropLast(1)))
        assertNull(MeshAddress.choose(c.take(3)))
        assertNull(MeshAddress.choose(emptyList()))
    }
}
