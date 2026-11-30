package com.js8call.example.service

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Splits the (tr)uSDX serial stream into CAT replies and receive audio.
 *
 * The radio sends CAT replies as ASCII ending in ';'. After a "US" reply it streams 8-bit audio
 * until the next ';' (the radio never sends that byte value as audio). Bytes come from the radio's
 * USB serial port in arbitrary chunks, so everything here has to cope with any split and with
 * garbage. Pure logic, no Android: unit-tested and fuzzed (`TruSdxStreamParserFuzz`).
 */
class TruSdxStreamParser(private val sink: Sink) {
    interface Sink {
        /** A CAT reply, including its ';'. */
        fun onCatMessage(message: String)

        /** A batch of 8-bit receive audio. */
        fun onAudioFrame(samplesU8: ByteArray)

        /** Buffered bytes were dropped to resynchronise (for example a runaway frame). */
        fun onResync(reason: String)
    }

    private val pending = ByteArrayOutputStream(MAX_FRAME_BYTES)
    private val audio = ByteArrayOutputStream(AUDIO_FLUSH_BYTES * 2)

    /** True while the radio is streaming audio (after "US", until the next ';'). */
    var streaming = false
        private set

    var totalBytes = 0L
        private set
    var audioBytes = 0L
        private set
    var catBytes = 0L
        private set
    var catMessages = 0L
        private set
    var resyncs = 0L
        private set

    /** Bytes held while waiting for the rest of a CAT reply. */
    val pendingBytes: Int get() = pending.size()

    fun reset() {
        pending.reset()
        audio.reset()
        streaming = false
        totalBytes = 0L
        audioBytes = 0L
        catBytes = 0L
        catMessages = 0L
        resyncs = 0L
    }

    fun feed(buffer: ByteArray, length: Int = buffer.size) {
        val n = length.coerceIn(0, buffer.size)
        if (n == 0) return
        totalBytes += n.toLong()
        if (pending.size() + n > MAX_FRAME_BYTES) {
            pending.reset()
            resyncs += 1
            sink.onResync("frame-overflow")
        }
        pending.write(buffer, 0, n)

        val data = pending.toByteArray()
        pending.reset()
        var start = 0
        for (index in data.indices) {
            if (data[index] == SEMICOLON) {
                val segment = data.copyOfRange(start, index)
                if (streaming) {
                    appendAudio(segment, force = true)
                    streaming = false
                } else {
                    handleCat(segment)
                }
                start = index + 1
            }
        }

        if (start < data.size) {
            val remain = data.copyOfRange(start, data.size)
            when {
                streaming -> appendAudio(remain, force = false)

                remain.size >= 2 && remain[0] == U && remain[1] == S -> {
                    streaming = true
                    appendAudio(remain.copyOfRange(2, remain.size), force = false)
                }

                // A runaway reply is dropped on the next call (frame-overflow) rather than here,
                // so a long reply split across reads still arrives whole.
                else -> pending.write(remain)
            }
        }
    }

    private fun handleCat(frame: ByteArray) {
        if (frame.isEmpty()) return
        if (frame.size >= 2 && frame[0] == U && frame[1] == S) {
            // A whole stream inside one segment: "US", audio, and the ';' that ended it. The
            // stream is already over, so flush the audio and stay out of streaming mode;
            // otherwise the next CAT reply would be swallowed as audio.
            catMessages += 1
            catBytes += 2
            appendAudio(frame.copyOfRange(2, frame.size), force = true)
            return
        }
        catMessages += 1
        catBytes += frame.size.toLong()
        sink.onCatMessage(String(frame, StandardCharsets.US_ASCII) + ";")
    }

    private fun appendAudio(data: ByteArray, force: Boolean) {
        if (data.isNotEmpty()) {
            audio.write(data, 0, data.size)
            audioBytes += data.size.toLong()
        }
        if (audio.size() >= AUDIO_FLUSH_BYTES || (force && audio.size() > 0)) {
            val batch = audio.toByteArray()
            audio.reset()
            sink.onAudioFrame(batch)
        }
    }

    companion object {
        const val MAX_FRAME_BYTES = 2048
        const val AUDIO_FLUSH_BYTES = 256
        private const val SEMICOLON = ';'.code.toByte()
        private val U = 'U'.code.toByte()
        private val S = 'S'.code.toByte()
    }
}
