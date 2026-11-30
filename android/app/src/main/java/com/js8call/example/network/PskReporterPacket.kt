package com.js8call.example.network

import java.util.Locale

/**
 * PSK Reporter's IPFIX packet format (https://pskreporter.info/pskdev.html): a message header,
 * optional template descriptors, the receiver record (our station), then a set of spot records.
 * Pure logic, no Android or sockets: unit-tested and fuzzed (`PskReporterPacketFuzz`).
 */
object PskReporterPacket {
    data class Station(val call: String, val grid: String, val programId: String, val antenna: String)

    data class Spot(val call: String, val grid: String, val snr: Int, val frequencyHz: Long, val mode: String, val timestampSeconds: Long)

    const val IPFIX_VERSION = 10
    const val TEMPLATE_ID_SENDER = 0x50e3
    const val TEMPLATE_ID_RECEIVER = 0x50e2
    const val ENTERPRISE_NUMBER = 30351
    const val REPORTER_SOURCE_AUTOMATIC = 1
    const val MAX_STRING_LENGTH = 254
    const val MIN_PAYLOAD_LENGTH = 508
    const val MAX_PAYLOAD_LENGTH = 10000

    /** A message being built: the header, descriptors and receiver record are already written. */
    class Message internal constructor(
        internal val writer: PacketWriter,
        private val lengthOffset: Int,
        private val exportTimeOffset: Int,
        private val sequenceOffset: Int,
        val includesDescriptors: Boolean
    ) {
        private val spots = PacketWriter()
        private val spotsLengthOffset: Int
        private var sealed = false

        /** Spots added so far. */
        var spotCount = 0
            private set

        init {
            spots.writeShort(TEMPLATE_ID_SENDER)
            spotsLengthOffset = spots.position
            spots.writeShort(0)
        }

        /** Length the finished message will have, padding included. */
        val estimatedLength: Int get() = estimatedLength(writer.size, spots.size)

        /** Adds [spot] if the message stays within [MAX_PAYLOAD_LENGTH]; false (and unchanged) if not. */
        fun tryAdd(spot: Spot): Boolean {
            check(!sealed) { "message already finished" }
            val before = spots.position
            writeSpot(spots, spot)
            if (estimatedLength > MAX_PAYLOAD_LENGTH) {
                spots.position = before
                return false
            }
            spotCount += 1
            return true
        }

        /** The finished packet, with [sequence] and [exportTimeSeconds] in its header. */
        fun finish(sequence: Int, exportTimeSeconds: Int): ByteArray {
            check(!sealed) { "message already finished" }
            sealed = true
            if (spotCount > 0) {
                spots.padTo4()
                spots.setShort(spotsLengthOffset, spots.size)
                writer.writeBytes(spots.toByteArray())
            }
            writer.padTo4()
            writer.setShort(lengthOffset, writer.size)
            writer.setInt(sequenceOffset, sequence)
            writer.setInt(exportTimeOffset, exportTimeSeconds)
            return writer.toByteArray()
        }
    }

    fun newMessage(observationId: Int, includeDescriptors: Boolean, station: Station): Message {
        val message = PacketWriter()
        message.writeShort(IPFIX_VERSION)
        val lengthOffset = message.position
        message.writeShort(0)
        val exportTimeOffset = message.position
        message.writeInt(0)
        val sequenceOffset = message.position
        message.writeInt(0)
        message.writeInt(observationId)
        if (includeDescriptors) {
            message.writeBytes(senderInfoDescriptor())
            message.writeBytes(receiverInfoDescriptor())
        }
        message.writeBytes(receiverRecord(station))
        return Message(message, lengthOffset, exportTimeOffset, sequenceOffset, includeDescriptors)
    }

    /** The band a frequency is in, for de-duplicating spots ("20m"; out-of-band: "14.4MHz"). */
    fun bandKey(frequencyHz: Long): String {
        val mhz = frequencyHz.toDouble() / 1_000_000.0
        return when {
            mhz in 1.8..2.0 -> "160m"
            mhz in 3.5..4.0 -> "80m"
            mhz in 5.0..5.5 -> "60m"
            mhz in 7.0..7.3 -> "40m"
            mhz in 10.0..10.2 -> "30m"
            mhz in 14.0..14.35 -> "20m"
            mhz in 18.0..18.2 -> "17m"
            mhz in 21.0..21.45 -> "15m"
            mhz in 24.8..25.0 -> "12m"
            mhz in 28.0..29.7 -> "10m"
            mhz in 50.0..54.0 -> "6m"
            mhz in 144.0..148.0 -> "2m"
            mhz in 420.0..450.0 -> "70cm"
            else -> String.format(Locale.US, "%.1fMHz", mhz)
        }
    }

    /** UTF-8, cut to [MAX_STRING_LENGTH] bytes at a character boundary. */
    fun encodeString(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_STRING_LENGTH) return bytes
        var idx = MAX_STRING_LENGTH
        while (idx > 0) {
            if ((bytes[idx].toInt() and 0xC0) != 0x80) return bytes.copyOf(idx)
            idx -= 1
        }
        return ByteArray(0)
    }

    internal fun estimatedLength(baseSize: Int, spotsSize: Int): Int {
        var len = baseSize + spotsSize
        len += padBytes(spotsSize)
        len += padBytes(len)
        return len
    }

    private fun padBytes(size: Int): Int {
        val rem = size % 4
        return if (rem == 0) 0 else 4 - rem
    }

    private fun senderInfoDescriptor(): ByteArray {
        val w = PacketWriter()
        w.writeShort(2)
        val lengthOffset = w.position
        w.writeShort(0)
        w.writeShort(TEMPLATE_ID_SENDER)
        w.writeShort(7)
        w.field(1, 0xFFFF) // senderCallsign
        w.field(5, 5) // frequency
        w.field(6, 1) // sNR
        w.field(10, 0xFFFF) // mode
        w.field(3, 0xFFFF) // senderLocator
        w.field(11, 1) // informationSource
        w.writeShort(150) // flowStartSeconds (IANA)
        w.writeShort(4)
        w.padTo4()
        w.setShort(lengthOffset, w.size)
        return w.toByteArray()
    }

    private fun receiverInfoDescriptor(): ByteArray {
        val w = PacketWriter()
        w.writeShort(3)
        val lengthOffset = w.position
        w.writeShort(0)
        w.writeShort(TEMPLATE_ID_RECEIVER)
        w.writeShort(4)
        w.writeShort(0)
        w.field(2, 0xFFFF) // receiverCallsign
        w.field(4, 0xFFFF) // receiverLocator
        w.field(8, 0xFFFF) // decodingSoftware
        w.field(9, 0xFFFF) // antennaInformation
        w.padTo4()
        w.setShort(lengthOffset, w.size)
        return w.toByteArray()
    }

    private fun receiverRecord(station: Station): ByteArray {
        val w = PacketWriter()
        w.writeShort(TEMPLATE_ID_RECEIVER)
        val lengthOffset = w.position
        w.writeShort(0)
        w.string(station.call)
        w.string(station.grid)
        w.string(station.programId)
        w.string(station.antenna)
        w.padTo4()
        w.setShort(lengthOffset, w.size)
        return w.toByteArray()
    }

    private fun writeSpot(w: PacketWriter, spot: Spot) {
        w.string(spot.call)
        val f = spot.frequencyHz
        w.writeByte((f shr 32).toInt())
        w.writeByte((f shr 24).toInt())
        w.writeByte((f shr 16).toInt())
        w.writeByte((f shr 8).toInt())
        w.writeByte(f.toInt())
        w.writeByte(spot.snr)
        w.string(spot.mode)
        w.string(spot.grid)
        w.writeByte(REPORTER_SOURCE_AUTOMATIC)
        w.writeInt(spot.timestampSeconds.toInt())
    }

    private fun PacketWriter.field(element: Int, length: Int) {
        writeShort(0x8000 + element)
        writeShort(length)
        writeInt(ENTERPRISE_NUMBER)
    }

    private fun PacketWriter.string(value: String) {
        val b = encodeString(value)
        writeByte(b.size)
        writeBytes(b)
    }

    internal class PacketWriter(initialSize: Int = 1024) {
        private var buffer = ByteArray(initialSize)
        var position: Int = 0
        val size: Int get() = position

        fun writeByte(value: Int) {
            ensure(1)
            buffer[position++] = value.toByte()
        }
        fun writeShort(value: Int) {
            writeByte(value shr 8)
            writeByte(value)
        }
        fun writeInt(value: Int) {
            writeShort(value shr 16)
            writeShort(value)
        }
        fun writeBytes(data: ByteArray) {
            ensure(data.size)
            data.copyInto(buffer, position, 0, data.size)
            position += data.size
        }
        fun padTo4() {
            repeat((4 - (position % 4)) % 4) { writeByte(0) }
        }
        fun setShort(offset: Int, value: Int) {
            buffer[offset] = (value shr 8).toByte()
            buffer[offset + 1] = value.toByte()
        }
        fun setInt(offset: Int, value: Int) {
            setShort(offset, value shr 16)
            setShort(offset + 2, value)
        }
        fun toByteArray(): ByteArray = buffer.copyOf(position)

        private fun ensure(extra: Int) {
            if (position + extra <= buffer.size) return
            var newSize = buffer.size * 2
            while (newSize < position + extra) newSize *= 2
            buffer = buffer.copyOf(newSize)
        }
    }
}
