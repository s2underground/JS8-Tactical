package com.js8call.example.dashboard

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.preference.PreferenceManager
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Runs the mesh dashboard while the engine service runs and the operator has it switched on
 * (Settings → Mesh dashboard). Listens only on the address of the Wi-Fi (or Ethernet) network the
 * tablet is on, normally the mesh node's, and follows it when that network changes; never on
 * cellular, a VPN or the tablet's own hotspot.
 */
class DashboardController(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)

    /** Binding and unbinding happen here, off the main thread. */
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "dashboard-control").apply { isDaemon = true } }
    private val guard = PinGuard()
    private var server: DashboardServer? = null
    private var boundKey: String? = null
    private val assets: Map<String, DashboardHttp.Asset> by lazy { loadAssets() }

    private val feedLock = Any()
    private var feedCache: String? = null
    private var feedCacheMs = 0L

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key.startsWith(PREFIX)) refresh()
    }

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        main.post(poll)
    }

    fun stop() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        main.removeCallbacks(poll)
        io.execute {
            stopServer()
            setStatus(null, "Off: the receiver isn't running.")
        }
        io.shutdown()
    }

    private fun refresh() {
        if (io.isShutdown) return
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        val pinOn = prefs.getBoolean(KEY_PIN_ENABLED, false)
        val pin = prefs.getString(KEY_PIN, "").orEmpty()
        val port = portFrom(prefs.getString(KEY_PORT, null))
        val address = if (enabled) runCatching { meshAddress() }.getOrNull() else null
        io.execute {
            when {
                !enabled -> {
                    stopServer()
                    setStatus(null, "Off")
                }

                pinOn && !validPin(pin) -> {
                    stopServer()
                    setStatus(null, "Not running: set a PIN of 4 to 12 digits, or turn the PIN off.")
                }

                address == null -> {
                    stopServer()
                    setStatus(null, "Waiting for a Wi-Fi network (the mesh). Not served on cellular or the tablet's hotspot.")
                }

                else -> {
                    val key = "${DashboardServer.hostPort(address, port)}|$pinOn"
                    if (server != null && key == boundKey) return@execute
                    stopServer()
                    val hostPort = DashboardServer.hostPort(address, port)
                    val http = DashboardHttp(
                        assets = assets,
                        feed = ::feed,
                        pin = {
                            if (prefs.getBoolean(KEY_PIN_ENABLED, false)) {
                                prefs.getString(KEY_PIN, "").orEmpty().ifEmpty {
                                    NO_ACCESS
                                }
                            } else {
                                null
                            }
                        },
                        hosts = { hostsFor(address, port) },
                        guard = guard
                    )
                    val s = DashboardServer(http, address, port, log = { Log.i(TAG, it) })
                    if (s.start()) {
                        server = s
                        boundKey = key
                        setStatus(
                            "http://$hostPort/",
                            "Open http://$hostPort/ in a browser on the mesh" + if (pinOn) " (PIN required)." else "."
                        )
                    } else {
                        setStatus(null, "Couldn't listen on $hostPort. Another app may be using port $port; try another port.")
                    }
                }
            }
        }
    }

    private fun stopServer() {
        server?.stop()
        server = null
        boundKey = null
    }

    /** The feed as JSON: built on the main thread (where Traffic lives), at most every [FEED_CACHE_MS]. */
    private fun feed(): String? = synchronized(feedLock) {
        val now = System.currentTimeMillis()
        feedCache?.takeIf { now - feedCacheMs < FEED_CACHE_MS }?.let { return it }
        var data: DashboardData? = null
        val done = CountDownLatch(1)
        main.post {
            try {
                data = com.js8call.example.ui.traffic.TrafficViewModel.of(context).dashboardData()
            } catch (e: RuntimeException) {
                Log.w(TAG, "dashboard feed failed: ${e.javaClass.simpleName}")
            } finally {
                done.countDown()
            }
        }
        if (!done.await(FEED_WAIT_MS, TimeUnit.MILLISECONDS)) return feedCache
        val json = data?.toJson() ?: return feedCache
        feedCache = json
        feedCacheMs = now
        json
    }

    @Suppress("DEPRECATION") // allNetworks: the callback API would add a lot for a 15 s check.
    private fun meshAddress(): InetAddress? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val candidates = cm.allNetworks.flatMap { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@flatMap emptyList()
            val lp = cm.getLinkProperties(n) ?: return@flatMap emptyList()
            lp.linkAddresses.map {
                MeshAddress.Candidate(
                    address = it.address,
                    wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                    ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                    cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                    vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                )
            }
        }
        return MeshAddress.choose(candidates)
    }

    private fun loadAssets(): Map<String, DashboardHttp.Asset> {
        fun read(name: String) = context.assets.open("dashboard/$name").use { it.readBytes() }
        return mapOf(
            "/" to DashboardHttp.Asset("text/html; charset=utf-8", read("index.html")),
            "/app.js" to DashboardHttp.Asset("text/javascript; charset=utf-8", read("app.js")),
            "/style.css" to DashboardHttp.Asset("text/css; charset=utf-8", read("style.css"))
        )
    }

    private fun setStatus(url: String?, text: String) {
        currentUrl = url
        status = text
    }

    companion object {
        private const val TAG = "Dashboard"
        const val PREFIX = "dashboard_"
        const val KEY_ENABLED = "dashboard_enabled"
        const val KEY_PIN_ENABLED = "dashboard_pin_enabled"
        const val KEY_PIN = "dashboard_pin"
        const val KEY_PORT = "dashboard_port"
        const val DEFAULT_PORT = 8380
        private const val POLL_MS = 15_000L
        private const val FEED_CACHE_MS = 3_000L
        private const val FEED_WAIT_MS = 3_000L

        /** A PIN no one can type (contains a control character): used if the PIN is cleared while running. */
        private const val NO_ACCESS = "\u0000locked"

        /** What Settings shows; updated as the server starts, moves or stops. */
        @Volatile var status: String = "Off"
            private set

        @Volatile var currentUrl: String? = null
            private set

        fun validPin(pin: String): Boolean = pin.length in 4..12 && pin.all { it in '0'..'9' }

        fun validPort(text: String?): Boolean = text?.trim()?.toIntOrNull()?.let { it in 1024..65535 } == true

        fun portFrom(text: String?): Int = text?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: DEFAULT_PORT

        fun hostsFor(address: InetAddress, port: Int): Set<String> {
            val hp = DashboardServer.hostPort(address, port)
            return if (port == 80) setOf(hp, hp.substringBeforeLast(':')) else setOf(hp)
        }
    }
}
