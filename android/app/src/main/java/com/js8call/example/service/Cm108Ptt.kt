package com.js8call.example.service

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.js8call.example.util.quietly
import java.util.Locale

/**
 * PTT through a GPIO pin of a USB sound card's C-Media CM108/CM119 chip, or a compatible one
 * (SSS1621/1623, AIOC). Digirig Lite and Digirig DR-891 key the radio this way, as do many
 * homemade interfaces built on cheap USB sound cards: there is no serial port to raise RTS on.
 *
 * The pin is set with a HID output report, the same one Hamlib (src/cm108.c) and Dire Wolf
 * (src/cm108.c) send through Linux hidraw: four bytes, [0, pin levels, pin directions, 0], with
 * bit n-1 for GPIO n. Android has no hidraw access for apps, so the report goes out as a USB HID
 * SET_REPORT control transfer on the chip's HID interface; the audio interfaces of the same card
 * stay with Android's audio system.
 */
internal object Cm108 {
    /** GPIO 3 is what Digirig, AIOC and most CM108 interfaces wire to PTT (Hamlib and Dire Wolf default to it too). */
    const val DEFAULT_GPIO = 3

    /** Preference keys. */
    const val PREF_DEVICE = "cm108_device"
    const val PREF_GPIO = "cm108_gpio"

    private const val CMEDIA_VID = 0x0d8c
    private const val SSS_VID = 0x0c76
    private const val AIOC_VID = 0x1209
    private const val AIOC_PID = 0x7388

    /** Chips known to have GPIO usable for PTT (the list Dire Wolf keys with). */
    fun isKnownChip(vendorId: Int, productId: Int): Boolean = when (vendorId) {
        CMEDIA_VID -> productId in 0x0008..0x000f || productId in setOf(0x0012, 0x0013, 0x0139, 0x013a, 0x013c)
        SSS_VID -> productId in setOf(0x1605, 0x1607, 0x160b)
        AIOC_VID -> productId == AIOC_PID
        else -> false
    }

    /** The HID output report that drives GPIO [gpio] (1-8) high (keyed) or low. */
    fun report(gpio: Int, keyed: Boolean): ByteArray {
        require(gpio in 1..8) { "GPIO $gpio is not 1-8" }
        val bit = 1 shl (gpio - 1)
        return byteArrayOf(0, (if (keyed) bit else 0).toByte(), bit.toByte(), 0)
    }

    /** The GPIO setting as a pin number: 1-8, else the default. */
    fun gpioFrom(text: String?): Int = text?.trim()?.toIntOrNull()?.takeIf { it in 1..8 } ?: DEFAULT_GPIO

    /** A USB sound card that has a HID interface: one the PTT setting can offer. */
    data class Candidate(val vendorId: Int, val productId: Int, val name: String, val deviceId: Int) {
        /** What the setting stores: survives unplugging, unlike Android's device id. */
        val key: String get() = String.format(Locale.US, "%04x:%04x", vendorId, productId)
        val known: Boolean get() = isKnownChip(vendorId, productId)
        val label: String get() = "$name ($key)" + if (known) "" else " - chip not known to have PTT"
    }

    /**
     * The card to use for [wanted]: "auto" (or nothing) takes the first known chip; a stored
     * "vvvv:pppp" takes that card. Null when nothing fits.
     */
    fun pick(candidates: List<Candidate>, wanted: String?): Candidate? {
        val w = wanted?.trim()?.lowercase(Locale.US).orEmpty()
        if (w.isEmpty() || w == "auto") return candidates.firstOrNull { it.known }
        return candidates.firstOrNull { it.key == w }
    }

    /** USB devices that have both an audio and a HID interface. */
    fun candidates(usb: UsbManager): List<Candidate> = usb.deviceList.values
        .filter { d -> hidInterface(d) != null && interfaces(d).any { it.interfaceClass == UsbConstants.USB_CLASS_AUDIO } }
        .map { d ->
            val name = runCatching { d.productName }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: "USB sound card"
            Candidate(d.vendorId, d.productId, name, d.deviceId)
        }
        .sortedWith(compareByDescending<Candidate> { it.known }.thenBy { it.key })

    fun hidInterface(device: UsbDevice): UsbInterface? = interfaces(device).firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }

    private fun interfaces(device: UsbDevice): List<UsbInterface> = (0 until device.interfaceCount).map { device.getInterface(it) }
}

/** Where the PTT report goes; a fake in tests. */
internal interface HidOutput {
    fun setOutputReport(report: ByteArray): Boolean
    fun close()
}

/** Keys the radio through one CM108 GPIO pin. Starts unkeyed; unkeys before closing. */
internal class Cm108Ptt(private val out: HidOutput, val gpio: Int) {
    init {
        require(gpio in 1..8) { "GPIO $gpio is not 1-8" }
    }

    @Volatile var keyed: Boolean = false
        private set

    /** Sets the pin; false when the report didn't go out. */
    @Synchronized
    fun setPtt(on: Boolean): Boolean {
        val ok = runCatching { out.setOutputReport(Cm108.report(gpio, on)) }.getOrDefault(false)
        if (ok) keyed = on
        return ok
    }

    /** Unkeys (best effort) and lets go of the card. */
    @Synchronized
    fun close() {
        setPtt(false)
        quietly { out.close() }
    }
}

/** The CM108's HID interface on Android: SET_REPORT control transfers to it. */
internal class UsbHidOutput private constructor(private val connection: UsbDeviceConnection, private val hid: UsbInterface) : HidOutput {
    override fun setOutputReport(report: ByteArray): Boolean = connection.controlTransfer(
        REQUEST_TYPE_CLASS_INTERFACE_OUT,
        HID_SET_REPORT,
        (HID_REPORT_OUTPUT shl 8) or 0,
        hid.id,
        report,
        report.size,
        TIMEOUT_MS
    ) == report.size

    override fun close() {
        quietly { connection.releaseInterface(hid) }
        quietly { connection.close() }
    }

    companion object {
        private const val REQUEST_TYPE_CLASS_INTERFACE_OUT = 0x21
        private const val HID_SET_REPORT = 0x09
        private const val HID_REPORT_OUTPUT = 0x02
        private const val TIMEOUT_MS = 500

        /**
         * Opens [device]'s HID interface. Claiming it detaches the system's HID driver from that
         * interface only (the card's volume buttons stop working until it's released); the audio
         * interfaces aren't touched. Null when the device can't be opened or claimed.
         */
        fun open(usb: UsbManager, device: UsbDevice): UsbHidOutput? {
            val hid = Cm108.hidInterface(device) ?: return null
            val connection = usb.openDevice(device) ?: return null
            if (!connection.claimInterface(hid, true)) {
                connection.close()
                return null
            }
            return UsbHidOutput(connection, hid)
        }
    }
}
