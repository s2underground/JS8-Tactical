package com.js8call.example.atak

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.reports.LatLon
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** CoT out to ATAK, against a local UDP socket standing in for ATAK. */
@RunWith(RobolectricTestRunner::class)
class AtakBridgeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private lateinit var atak: DatagramSocket

    @Before fun setUp() {
        atak = DatagramSocket(0, InetAddress.getLoopbackAddress())
        prefs.edit().putBoolean(AtakBridge.KEY_ENABLED, true).putString(AtakBridge.KEY_TARGET, "custom")
            .putString(AtakBridge.KEY_HOST, "127.0.0.1").putString(AtakBridge.KEY_PORT, atak.localPort.toString()).commit()
        AtakBridge.resendAll()
    }

    @After fun tearDown() {
        atak.close()
    }

    private fun receive(ms: Int = 3_000): String? {
        atak.soTimeout = ms
        val buf = ByteArray(16_384)
        val p = DatagramPacket(buf, buf.size)
        return try {
            atak.receive(p)
            String(buf, 0, p.length, Charsets.UTF_8)
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    private fun point(uid: String, remarks: String = "SITREP GREEN", staleMs: Long = System.currentTimeMillis() + 3_600_000L) = Cot.Point(
        uid, "a-f-G", "KN4XYZ",
        LatLon(
            36.16,
            -86.78
        ),
        9999999.0, System.currentTimeMillis(), staleMs, 0xFF00FF00.toInt(), remarks
    )

    @Test fun targets() {
        assertEquals(atak.localPort, AtakBridge.target(app).port)
        prefs.edit().putString(AtakBridge.KEY_HOST, " ").putString(AtakBridge.KEY_PORT, "99999").commit()
        assertEquals(AtakBridge.Target("127.0.0.1", 4242, "127.0.0.1:4242"), AtakBridge.target(app))
        prefs.edit().putString(AtakBridge.KEY_TARGET, "mesh").commit()
        assertEquals("239.2.3.1", AtakBridge.target(app).host)
        prefs.edit().putString(AtakBridge.KEY_TARGET, "local").commit()
        assertEquals(4242, AtakBridge.target(app).port)
    }

    @Test fun staleTimeIsBounded() {
        assertEquals(24 * 3_600_000L, AtakBridge.staleAfterMs(app))
        prefs.edit().putString(AtakBridge.KEY_STALE_HOURS, "0").commit()
        assertEquals(360_000L, AtakBridge.staleAfterMs(app))
        prefs.edit().putString(AtakBridge.KEY_STALE_HOURS, "junk").commit()
        assertEquals(24 * 3_600_000L, AtakBridge.staleAfterMs(app))
    }

    @Test fun pointsAreSentOnceUntilTheyChange() {
        val a = point("js8-a")
        AtakBridge.sync(app, listOf(a, point("js8-gone", staleMs = 1)))
        val first = receive()!!
        assertTrue(first, "js8-a" in first && "KN4XYZ" in first)
        assertNull("stale points are not sent", receive(500))

        AtakBridge.sync(app, listOf(a))
        assertNull("unchanged: not sent again", receive(500))

        AtakBridge.sync(app, listOf(a.copy(remarks = "SITREP RED")))
        assertTrue(receive()!!.contains("SITREP RED"))
        assertTrue(AtakBridge.status.sentPackets >= 2)
        assertNull(AtakBridge.status.lastError)
    }

    @Test fun offSendsNothing() {
        prefs.edit().putBoolean(AtakBridge.KEY_ENABLED, false).commit()
        AtakBridge.sync(app, listOf(point("js8-off")))
        assertNull(receive(500))
    }

    @Test fun aTestPointAndRemovingEverythingSent() {
        val done = CountDownLatch(1)
        var err: String? = "unset"
        AtakBridge.sendTest(app, LatLon(36.16, -86.78)) {
            err = it
            done.countDown()
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertNull(err)
        assertTrue(receive()!!.contains("JS8-Tactical.test"))

        AtakBridge.sync(app, listOf(point("js8-b")))
        receive()
        val removed = CountDownLatch(1)
        var count = -1
        AtakBridge.removeAll(app) { n, _ ->
            count = n
            removed.countDown()
        }
        assertTrue(removed.await(5, TimeUnit.SECONDS))
        assertTrue("$count", count >= 1)
        val deletes = generateSequence { receive(1_000) }.toList()
        assertTrue(deletes.toString(), deletes.any { "js8-b" in it } && deletes.any { "JS8-Tactical.test" in it })
    }

    @Test fun aBadHostIsReported() {
        prefs.edit().putString(AtakBridge.KEY_HOST, "no such host.invalid").commit()
        val done = CountDownLatch(1)
        var err: String? = null
        AtakBridge.sendTest(app, LatLon(0.0, 0.0)) {
            err = it
            done.countDown()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertNotNull(err)
        assertNotNull(AtakBridge.status.lastError)
    }

    /** Runs [work] on [threads] threads released together; returns what any of them threw. */
    private fun together(threads: Int, work: (Int) -> Unit): List<Throwable> {
        val start = CyclicBarrier(threads)
        val errors = ConcurrentLinkedQueue<Throwable>()
        (0 until threads).map { t ->
            thread {
                try {
                    start.await()
                    work(t)
                } catch (e: Throwable) {
                    errors += e
                }
            }
        }.forEach { it.join(10_000) }
        return errors.toList()
    }

    private fun uidsReceived(): List<String> = generateSequence { receive(1_000) }
        .mapNotNull { Regex("uid=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }.toList()

    /** The traffic picture is rebuilt on several threads: each new point still goes out exactly once. */
    @Test fun syncFromManyThreadsAtOnceSendsEachPointOnce() {
        atak.receiveBufferSize = 1 shl 20
        val points = (0 until 40).map { point("js8-many-$it") }
        val errors = together(8) { t ->
            // Every thread offers every point, in its own order, a few times.
            repeat(3) { AtakBridge.sync(app, points.shuffled(kotlin.random.Random(t * 10 + it))) }
        }
        assertTrue(errors.toString(), errors.isEmpty())
        val sent = uidsReceived()
        assertEquals(sent.toString(), points.map { it.uid }.toSet(), sent.toSet())
        assertEquals("each point once: $sent", points.size, sent.size)
    }

    /** sync, resendAll and removeAll from different threads at once: nothing throws and all still works. */
    @Test fun syncResendAndRemoveAllAtOnceKeepWorking() {
        atak.receiveBufferSize = 1 shl 20
        val removed = CountDownLatch(4)
        val errors = together(12) { t ->
            repeat(20) { i ->
                when (t % 3) {
                    0 -> AtakBridge.sync(app, (0 until 30).map { point("js8-mix-${(it + i) % 50}") })
                    1 -> AtakBridge.resendAll()
                    else -> if (i % 5 == 0) AtakBridge.removeAll(app) { _, _ -> removed.countDown() }
                }
            }
        }
        assertTrue(errors.toString(), errors.isEmpty())
        assertTrue(removed.await(10, TimeUnit.SECONDS))
        uidsReceived()

        // Afterwards the bridge is in a sane state: a new point is sent once, and not again.
        val fresh = point("js8-after-mix")
        AtakBridge.sync(app, listOf(fresh))
        assertEquals(listOf("js8-after-mix"), uidsReceived())
        AtakBridge.sync(app, listOf(fresh))
        assertNull(receive(500))
    }
}
