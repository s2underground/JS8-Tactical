package com.js8call.example.service

import android.app.Application
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.testing.AppScreens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/** Asking Android for a USB device, and finding one. */
@RunWith(RobolectricTestRunner::class)
class UsbPermissionHelperTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val usb get() = app.getSystemService(UsbManager::class.java)

    private fun device(name: String, vid: Int = 0x10c4, pid: Int = 0xea60): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        ReflectionHelpers.setField(it, "mName", name)
        ReflectionHelpers.setField(it, "mVendorId", vid)
        ReflectionHelpers.setField(it, "mProductId", pid)
        ReflectionHelpers.setField(it, "mConfigurations", arrayOf<android.hardware.usb.UsbConfiguration>())
        ReflectionHelpers.setField(it, "mInterfaces", arrayOf<android.hardware.usb.UsbInterface>())
    }

    /** What Android sends back once the operator answers its dialog. */
    private fun answer() {
        app.sendBroadcast(Intent("com.js8call.example.USB_PERMISSION").setPackage(app.packageName))
        AppScreens.idle()
    }

    @Test fun findingDevices() {
        assertNull(UsbPermissionHelper.findFirstUsbDevice(app))
        val d = device("/dev/bus/usb/001/002")
        shadowOf(usb).addOrUpdateUsbDevice(d, false)
        assertEquals(d, UsbPermissionHelper.findFirstUsbDevice(app))
        assertEquals(d, UsbPermissionHelper.findUsbDeviceById(app, d.deviceId))
        assertNull(UsbPermissionHelper.findUsbDeviceById(app, d.deviceId + 1))
        assertFalse(UsbPermissionHelper.hasPermission(app, d))
    }

    @Test fun aDeviceAlreadyAllowedAnswersAtOnce() {
        val d = device("/dev/bus/usb/001/003")
        shadowOf(usb).addOrUpdateUsbDevice(d, true)
        var got: Boolean? = null
        UsbPermissionHelper.requestPermission(app, d) { got = it }
        assertEquals(true, got)
    }

    @Test fun theOperatorsAnswerComesBack() {
        val d = device("/dev/bus/usb/001/004")
        shadowOf(usb).addOrUpdateUsbDevice(d, false)
        val answers = mutableListOf<Boolean>()
        UsbPermissionHelper.requestPermission(app, d) { answers += it }
        assertTrue("waits for the answer", answers.isEmpty())
        shadowOf(usb).addOrUpdateUsbDevice(d, true) // the operator taps Allow
        answer()
        assertEquals(listOf(true), answers)
        answer() // the receiver is gone after one answer
        assertEquals(listOf(true), answers)

        UsbPermissionHelper.requestPermission(app, device("/dev/bus/usb/001/005").also { shadowOf(usb).addOrUpdateUsbDevice(it, false) }) {
            answers +=
                it
        }
        answer() // denied
        assertEquals(listOf(true, false), answers)
    }
}
