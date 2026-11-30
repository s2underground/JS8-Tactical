package com.js8call.example.service

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** RigCtlClient against a fake rigctld on localhost: what it sends, and how it reads replies. */
class RigCtlClientTest {
    private lateinit var server: ServerSocket
    private val received = CopyOnWriteArrayList<String>()

    @Volatile private var reply: (String) -> String? = { "RPRT 0\n" }

    @Volatile private var dropNext = false

    @Before fun start() {
        server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val s = server.accept()
                    thread(isDaemon = true) {
                        s.use { sock ->
                            val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                            val w = sock.getOutputStream()
                            while (true) {
                                val line = r.readLine() ?: break
                                received += line
                                if (dropNext) {
                                    dropNext = false
                                    break
                                }
                                reply(line)?.let {
                                    w.write(it.toByteArray())
                                    w.flush()
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    @After fun stop() = server.close()

    private fun client() = RigCtlClient("127.0.0.1", server.localPort)

    @Test fun setsFrequencyAndPtt() {
        val c = client()
        assertTrue(c.setFrequency(7_078_000))
        assertTrue(c.setPtt(true))
        assertTrue(c.setPtt(false))
        assertEquals(listOf("F 7078000", "T 1", "T 0"), received.toList())
        c.disconnect()
    }

    @Test fun errorReplyIsFailure() {
        reply = { "RPRT -9\n" }
        assertFalse(client().setPtt(true))
    }

    @Test fun silentServerTimesOut() {
        reply = { null }
        val c = client()
        assertTrue(c.connect(500))
        val t0 = System.currentTimeMillis()
        assertNull(c.sendCommand("f"))
        assertTrue("took ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 5_000)
    }

    @Test fun oversizedReplyIsRejected() {
        reply = { "R".repeat(100_000) + "\n" }
        assertNull(client().sendCommand("f"))
    }

    @Test fun reconnectsAfterTheServerDropsTheLink() {
        val c = client()
        assertTrue(c.setPtt(false))
        dropNext = true // rigctld restarts: closes the link without replying
        assertFalse(c.setFrequency(7_078_000))
        assertTrue(c.setFrequency(14_078_000)) // next command reconnects
        assertEquals("F 14078000", received.last())
    }
}
