package com.js8call.core

/**
 * JNI wrapper for Hamlib rig control on Android.
 */
class HamlibRigControl {
    companion object {
        /**
         * Waits up to [timeoutMs] for any rig open that timed out to finish in the background.
         * Such an open goes on using the USB serial bridge and closes it when it gives up, so the
         * bridge must not be reopened (another port, a new session) until it has. True when
         * none is left running. Blocks: call off the main thread.
         */
        fun waitForPendingOpens(timeoutMs: Long): Boolean {
            JS8Native.load()
            return nativeWaitForPendingOpens(timeoutMs)
        }

        @JvmStatic
        private external fun nativeWaitForPendingOpens(timeoutMs: Long): Boolean
    }

    // The native library loads with the first instance (or waitForPendingOpens), not when the class
    // is first touched: see JS8Native.
    init {
        JS8Native.load()
    }

    @Volatile
    private var handle: Long = 0

    @Volatile
    private var closedForGood = false

    @Synchronized
    fun open(rigModel: Int, deviceId: Int, portIndex: Int, baudRate: Int, dataBits: Int, stopBits: Int, parity: String): Boolean {
        if (closedForGood) return false
        close()
        val nativeHandle = nativeOpen(
            rigModel,
            deviceId,
            portIndex,
            baudRate,
            dataBits,
            stopBits,
            parity
        )
        if (nativeHandle == 0L) {
            return false
        }
        handle = nativeHandle
        return true
    }

    @Synchronized
    fun openSerialPath(rigModel: Int, serialPath: String, baudRate: Int, dataBits: Int, stopBits: Int, parity: String): Boolean {
        if (closedForGood) return false
        close()
        val nativeHandle = nativeOpenWithPath(
            rigModel,
            serialPath,
            baudRate,
            dataBits,
            stopBits,
            parity
        )
        if (nativeHandle == 0L) {
            return false
        }
        handle = nativeHandle
        return true
    }

    @Synchronized
    fun close() {
        val active = handle
        if (active != 0L) {
            nativeClose(active)
            handle = 0
        }
    }

    @Synchronized
    fun shutdown() {
        closedForGood = true
        close()
    }

    @Synchronized
    fun setFrequency(frequencyHz: Long): Boolean {
        val active = handle
        if (active == 0L) return false
        return nativeSetFrequency(active, frequencyHz)
    }

    /** The radio's dial in Hz as the radio reports it (not Hamlib's cache); null if it can't be read. */
    @Synchronized
    fun getFrequency(): Long? {
        val active = handle
        if (active == 0L) return null
        return nativeGetFrequency(active).takeIf { it > 0 }
    }

    @Synchronized
    fun setPtt(enabled: Boolean): Boolean {
        val active = handle
        if (active == 0L) return false
        return nativeSetPtt(active, enabled)
    }

    @Synchronized
    fun setMode(mode: String, passband: Int): Boolean {
        val active = handle
        if (active == 0L) return false
        return nativeSetMode(active, mode, passband)
    }

    fun isOpen(): Boolean = handle != 0L

    fun getLastError(): String = nativeGetLastError()

    private external fun nativeOpen(
        rigModel: Int,
        deviceId: Int,
        portIndex: Int,
        baudRate: Int,
        dataBits: Int,
        stopBits: Int,
        parity: String
    ): Long
    private external fun nativeOpenWithPath(
        rigModel: Int,
        serialPath: String,
        baudRate: Int,
        dataBits: Int,
        stopBits: Int,
        parity: String
    ): Long

    private external fun nativeClose(handle: Long)
    private external fun nativeSetFrequency(handle: Long, frequencyHz: Long): Boolean
    private external fun nativeGetFrequency(handle: Long): Long
    private external fun nativeSetPtt(handle: Long, enabled: Boolean): Boolean
    private external fun nativeSetMode(handle: Long, mode: String, passband: Int): Boolean
    private external fun nativeGetLastError(): String
}
