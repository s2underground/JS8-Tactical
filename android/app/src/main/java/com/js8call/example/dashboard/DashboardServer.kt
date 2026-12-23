package com.js8call.example.dashboard

import com.js8call.example.util.quietly
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The mesh dashboard's listening socket. Bound to one address (the mesh Wi-Fi's), never to all
 * interfaces. Each connection gets one request and one answer, then closes. A slow or silent
 * client is dropped after [readTimeoutMs]; at most [workers] requests are answered at once and
 * [backlog] more wait, the rest are closed straight away.
 */
class DashboardServer(
    private val http: DashboardHttp,
    private val address: InetAddress,
    private val port: Int,
    private val readTimeoutMs: Int = 5_000,
    private val workers: Int = 4,
    private val backlog: Int = 16,
    private val log: (String) -> Unit = {}
) {
    @Volatile private var socket: ServerSocket? = null
    private var pool: ThreadPoolExecutor? = null
    private var acceptor: Thread? = null

    val boundPort: Int get() = socket?.localPort ?: -1

    /** Starts listening; false (and logged) if the address or port can't be used. */
    @Synchronized
    fun start(): Boolean {
        if (socket != null) return true
        val s = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(address, port), backlog)
            }
        } catch (e: IOException) {
            log("dashboard: can't listen on ${hostPort(address, port)}: ${e.javaClass.simpleName}")
            return false
        }
        socket = s
        val p = ThreadPoolExecutor(
            1,
            workers,
            30,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(backlog)
        ) { r -> Thread(r, "dashboard-http").apply { isDaemon = true } }
        pool = p
        acceptor = Thread({ acceptLoop(s, p) }, "dashboard-accept").apply {
            isDaemon = true
            start()
        }
        log("dashboard: listening on ${hostPort(address, s.localPort)}")
        return true
    }

    @Synchronized
    fun stop() {
        val s = socket ?: return
        socket = null
        quietly { s.close() }
        pool?.shutdownNow()
        pool = null
        acceptor = null
        log("dashboard: stopped")
    }

    private fun acceptLoop(s: ServerSocket, p: ThreadPoolExecutor) {
        while (!s.isClosed) {
            val c = try {
                s.accept()
            } catch (e: IOException) {
                break
            }
            try {
                p.execute { serve(c) }
            } catch (e: RejectedExecutionException) {
                quietly { c.close() }
            }
        }
    }

    private fun serve(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = readTimeoutMs
                val client = sock.inetAddress?.hostAddress ?: "?"
                val response = readRequest(sock)?.let { parsed ->
                    when (parsed) {
                        is HttpRequestParser.Result.Ok -> http.handle(parsed.request, client)
                        is HttpRequestParser.Result.Bad -> http.badRequest(parsed.status)
                    }
                } ?: return
                sock.getOutputStream().apply {
                    write(response.encode())
                    flush()
                }
            } catch (e: IOException) {
                // Client went away or timed out: nothing to answer.
            } catch (e: RuntimeException) {
                log("dashboard: request failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Reads until the end of the request head; null if the client closed or went quiet first. */
    private fun readRequest(sock: Socket): HttpRequestParser.Result? {
        val buf = ByteArray(HttpRequestParser.MAX_HEAD_BYTES + 1)
        var len = 0
        val input = sock.getInputStream()
        val deadline = System.nanoTime() + readTimeoutMs * 1_000_000L
        while (true) {
            if (System.nanoTime() > deadline) return null
            val n = try {
                input.read(buf, len, buf.size - len)
            } catch (e: SocketTimeoutException) {
                return null
            }
            if (n < 0) return null
            len += n
            val end = HttpRequestParser.headEnd(buf, len)
            if (end >= 0) return HttpRequestParser.parse(buf, end)
            if (len >= HttpRequestParser.MAX_HEAD_BYTES) return HttpRequestParser.Result.Bad(431)
        }
    }

    companion object {
        fun hostPort(address: InetAddress, port: Int): String =
            if (address is Inet4Address) "${address.hostAddress}:$port" else "[${address.hostAddress}]:$port"
    }
}

/**
 * Which address the dashboard listens on: an IPv4 address of a Wi-Fi or Ethernet network (the mesh
 * node), never cellular, a VPN, or the phone's own hotspot. Pure so the choice is unit-tested.
 */
object MeshAddress {
    data class Candidate(val address: InetAddress, val wifi: Boolean, val ethernet: Boolean, val cellular: Boolean, val vpn: Boolean)

    fun choose(candidates: List<Candidate>): InetAddress? = candidates
        .filter { (it.wifi || it.ethernet) && !it.cellular && !it.vpn }
        .map { it.address }
        .filter { it is Inet4Address && !it.isLoopbackAddress && !it.isAnyLocalAddress && !it.isMulticastAddress }
        // Private (10/8, 172.16/12, 192.168/16) first, then link-local, then anything else.
        .sortedBy {
            if (it.isSiteLocalAddress) {
                0
            } else if (it.isLinkLocalAddress) {
                1
            } else {
                2
            }
        }
        .firstOrNull()
}
