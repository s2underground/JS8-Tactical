package com.js8call.example.testing

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A Bluetooth device whose every RFCOMM socket is its own (Robolectric's default hands out one
 * shared socket), recorded by service UUID so a test can play the radio on each channel through
 * [org.robolectric.shadows.ShadowBluetoothSocket]'s pipes. Use with
 * `@Config(shadows = [FakeBluetoothDevice::class])`.
 */
@Implements(BluetoothDevice::class)
class FakeBluetoothDevice : ShadowBluetoothDevice() {
    companion object {
        val sockets = CopyOnWriteArrayList<Pair<UUID, BluetoothSocket>>()
        fun reset() = sockets.clear()
        fun socketFor(uuid: UUID): BluetoothSocket? = sockets.lastOrNull { it.first == uuid }?.second
    }

    @Implementation
    override fun createRfcommSocketToServiceRecord(uuid: UUID): BluetoothSocket =
        Shadow.newInstanceOf(BluetoothSocket::class.java).also { sockets += uuid to it }

    @Implementation
    fun createInsecureRfcommSocketToServiceRecord(uuid: UUID): BluetoothSocket = createRfcommSocketToServiceRecord(uuid)
}
