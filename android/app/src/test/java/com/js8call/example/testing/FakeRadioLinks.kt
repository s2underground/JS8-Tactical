// Robolectric shadows must use the framework's own method names (__constructor__ and the like).
@file:Suppress("ktlint:standard:function-naming")

package com.js8call.example.testing

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.js8call.core.HamlibRigControl
import com.js8call.core.QmxDirectSerial
import com.js8call.core.TruSdxDirectSerial
import com.js8call.core.UsbSerialBridge
import com.js8call.example.util.quietly
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * A USB radio for JVM tests: a USB device Android lists (with permission granted), a serial port
 * the test reads and writes like the radio's end of the cable, and Hamlib's native calls recorded.
 *
 * Use with `@Config(instrumentedPackages = ["com.js8call.core"],
 *   shadows = [ShadowJS8Native::class, FakeJS8Engine::class, FakeUsbSerial::class, FakeHamlib::class])`.
 */
object FakeUsbRadio {
    /**
     * Plugs in a USB device (vendor/product ids as given) and grants permission. Returns the
     * `rig_hamlib_usb_port` value that selects it.
     */
    fun plugIn(ctx: Context, vendorId: Int = 0x10c4, productId: Int = 0xea60, name: String = "/dev/bus/usb/001/002"): String {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", name)
        ReflectionHelpers.setField(device, "mVendorId", vendorId)
        ReflectionHelpers.setField(device, "mProductId", productId)
        ReflectionHelpers.setField(device, "mConfigurations", arrayOf<android.hardware.usb.UsbConfiguration>())
        ReflectionHelpers.setField(device, "mInterfaces", arrayOf<android.hardware.usb.UsbInterface>())
        shadowOf(ctx.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(device, true)
        return "android-usb:${device.deviceId}:0"
    }

    fun reset() {
        FakeUsbSerial.reset()
        FakeHamlib.reset()
        FakeDirectSerial.reset()
        FakeQmxSerial.reset()
    }
}

/** The app's USB serial port: bytes the app writes are recorded; bytes the test "sends from the radio" are read. */
@Implements(UsbSerialBridge::class)
class FakeUsbSerial {
    data class Opened(val deviceId: Int, val portIndex: Int, val baud: Int)

    companion object {
        val opened = CopyOnWriteArrayList<Opened>()
        private val written = ByteArrayOutputStream()
        private val fromRadio = LinkedBlockingQueue<ByteArray>()
        val rts = CopyOnWriteArrayList<Boolean>()
        val dtr = CopyOnWriteArrayList<Boolean>()

        @Volatile var isOpen = false

        fun reset() {
            opened.clear()
            synchronized(written) { written.reset() }
            fromRadio.clear()
            rts.clear()
            dtr.clear()
            isOpen = false
        }

        /** Everything the app has written to the radio so far, as ASCII. */
        fun writtenText(): String = synchronized(written) { String(written.toByteArray(), Charsets.ISO_8859_1) }

        /** Bytes from the radio to the app. */
        fun radioSends(bytes: ByteArray) {
            fromRadio.put(bytes)
        }
        fun radioSends(text: String) = radioSends(text.toByteArray(Charsets.US_ASCII))
    }

    @Implementation fun __constructor__(context: Context) = Unit

    @Implementation fun registerNative() = Unit

    @Implementation fun unregisterNative() = Unit

    @Implementation fun getActivePortIndex(): Int? = opened.lastOrNull()?.portIndex

    @Implementation
    fun open(deviceId: Int, portIndex: Int, baudRate: Int, dataBits: Int, stopBits: Int, parity: Int): Boolean {
        opened += Opened(deviceId, portIndex, baudRate)
        isOpen = true
        return true
    }

    @Implementation
    fun read(buffer: ByteArray, timeoutMs: Int): Int {
        val chunk = fromRadio.poll(minOf(timeoutMs, 20).toLong().coerceAtLeast(1), TimeUnit.MILLISECONDS) ?: return 0
        val n = minOf(chunk.size, buffer.size)
        chunk.copyInto(buffer, 0, 0, n)
        if (n < chunk.size) fromRadio.put(chunk.copyOfRange(n, chunk.size)) // the rest on the next read
        return n
    }

    @Implementation
    fun write(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        synchronized(written) { written.write(buffer, 0, length) }
        return length
    }

    @Implementation fun setRts(enabled: Boolean): Boolean {
        rts += enabled
        return true
    }

    @Implementation fun setDtr(enabled: Boolean): Boolean {
        dtr += enabled
        return true
    }

    @Implementation fun purge(): Boolean = true

    @Implementation fun isDeviceAttached(): Boolean = isOpen

    @Implementation fun close() {
        isOpen = false
    }

    @Implementation fun shutdown() {
        isOpen = false
    }
}

/** Hamlib's native rig control: an open always succeeds; every command is recorded. */
@Implements(HamlibRigControl::class)
class FakeHamlib {
    data class Open(val model: Int, val deviceId: Int, val portIndex: Int, val baud: Int)

    companion object {
        val opens = CopyOnWriteArrayList<Open>()
        val frequencies = CopyOnWriteArrayList<Long>()
        val ptt = CopyOnWriteArrayList<Boolean>()
        val modes = CopyOnWriteArrayList<String>()

        /** How long closing the rig link takes (a Xiegu over USB: about a second). */
        @Volatile var closeDelayMs = 0L

        /**
         * What the radio reads back as its dial: null follows the last frequency set (a radio
         * that tunes); a value is a radio stuck there (issue #124); -1 is a radio that can't say.
         */
        @Volatile var dialReads: Long? = null

        fun reset() {
            closeDelayMs = 0L
            dialReads = null
            opens.clear()
            frequencies.clear()
            ptt.clear()
            modes.clear()
        }

        @JvmStatic @Implementation
        fun nativeWaitForPendingOpens(timeoutMs: Long): Boolean = true
    }

    @Implementation fun nativeGetLastError(): String = ""

    @Implementation
    fun nativeOpen(rigModel: Int, deviceId: Int, portIndex: Int, baudRate: Int, dataBits: Int, stopBits: Int, parity: String): Long {
        opens += Open(rigModel, deviceId, portIndex, baudRate)
        return 1L
    }

    @Implementation
    fun nativeOpenWithPath(rigModel: Int, serialPath: String, baudRate: Int, dataBits: Int, stopBits: Int, parity: String): Long {
        opens += Open(rigModel, -1, -1, baudRate)
        return 1L
    }

    @Implementation fun nativeClose(handle: Long) {
        if (closeDelayMs > 0) Thread.sleep(closeDelayMs)
    }

    @Implementation fun nativeSetFrequency(handle: Long, frequencyHz: Long): Boolean {
        frequencies += frequencyHz
        return true
    }

    @Implementation fun nativeGetFrequency(handle: Long): Long = dialReads ?: frequencies.lastOrNull() ?: -1L

    @Implementation fun nativeSetPtt(handle: Long, enabled: Boolean): Boolean {
        ptt += enabled
        return true
    }

    @Implementation fun nativeSetMode(handle: Long, mode: String, passband: Int): Boolean {
        modes += mode
        return true
    }
}

/**
 * The direct serial port the truSDX and QMX sessions use: what the app writes is recorded; the
 * test plays the radio by handing bytes to the app's listener, as the port's reader thread would.
 */
@Implements(TruSdxDirectSerial::class)
class FakeDirectSerial {
    companion object {
        @Volatile private var listener: TruSdxDirectSerial.Listener? = null
        private val written = ByteArrayOutputStream()
        val opened = CopyOnWriteArrayList<Int>()

        @Volatile var isOpen = false

        /** Replies the radio gives as soon as the app writes the matching command (e.g. "ID;" to "ID020;"). */
        val autoReplies = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun reset() {
            listener = null
            synchronized(written) { written.reset() }
            opened.clear()
            isOpen = false
            autoReplies.clear()
        }

        fun writtenText(): String = synchronized(written) { String(written.toByteArray(), Charsets.ISO_8859_1) }

        /** Bytes from the radio to the app. */
        fun radioSends(bytes: ByteArray) {
            checkNotNull(listener) { "port not open" }.onData(bytes)
        }
        fun radioSends(text: String) = radioSends(text.toByteArray(Charsets.ISO_8859_1))
    }

    @Implementation fun __constructor__(context: Context) = Unit

    @Implementation fun setListener(l: TruSdxDirectSerial.Listener?) {
        listener = l
    }

    @Implementation
    fun open(deviceId: Int, portIndex: Int, baudRate: Int, dataBits: Int, stopBits: Int, parity: Int): Boolean {
        opened += baudRate
        isOpen = true
        return true
    }

    @Implementation fun read(buffer: ByteArray, timeoutMs: Int): Int = 0

    @Implementation
    fun write(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        val text = String(buffer, 0, length, Charsets.ISO_8859_1)
        synchronized(written) { written.write(buffer, 0, length) }
        autoReplies.forEach { (cmd, reply) ->
            if (cmd in
                text
            ) {
                kotlin.concurrent.thread(isDaemon = true) { quietly { listener?.onData(reply.toByteArray(Charsets.ISO_8859_1)) } }
            }
        }
        return length
    }

    @Implementation fun setRts(enabled: Boolean): Boolean = true

    @Implementation fun setDtr(enabled: Boolean): Boolean = true

    @Implementation fun purge(): Boolean = true

    @Implementation fun close() {
        isOpen = false
    }
}

/** The QMX's own CAT port: recorded like [FakeDirectSerial], with replies the radio gives to commands. */
@Implements(QmxDirectSerial::class)
class FakeQmxSerial {
    companion object {
        @Volatile private var listener: QmxDirectSerial.Listener? = null
        private val written = ByteArrayOutputStream()

        @Volatile var isOpen = false
        val autoReplies = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun reset() {
            listener = null
            synchronized(written) { written.reset() }
            isOpen = false
            autoReplies.clear()
        }
        fun writtenText(): String = synchronized(written) { String(written.toByteArray(), Charsets.ISO_8859_1) }
        fun radioSends(text: String) {
            checkNotNull(listener) { "port not open" }.onData(text.toByteArray(Charsets.ISO_8859_1))
        }
    }

    @Implementation fun __constructor__(context: Context) = Unit

    @Implementation fun setListener(l: QmxDirectSerial.Listener?) {
        listener = l
    }

    @Implementation fun open(deviceId: Int, portIndex: Int, baudRate: Int): Boolean {
        isOpen = true
        return true
    }

    @Implementation
    fun write(data: ByteArray, timeoutMs: Int): Boolean {
        val text = String(data, Charsets.ISO_8859_1)
        synchronized(written) { written.write(data) }
        autoReplies.forEach { (cmd, reply) ->
            if (cmd in
                text
            ) {
                kotlin.concurrent.thread(isDaemon = true) { quietly { listener?.onData(reply.toByteArray(Charsets.ISO_8859_1)) } }
            }
        }
        return true
    }

    @Implementation fun close() {
        isOpen = false
    }
}
