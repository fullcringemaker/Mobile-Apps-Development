package com.example.usbcommunicator

import android.util.Base64
import java.io.ByteArrayOutputStream

internal class UsbFrames(private val receive: (Char, String?, ByteArray?) -> Unit) {
    private val pending = ByteArrayOutputStream()
    private var overflow = false
    private val tokenFormat = Regex("[0-9a-f]{32}")

    fun feed(bytes: ByteArray, count: Int) {
        var start = 0
        for (i in 0 until count) {
            if (bytes[i] != 10.toByte()) continue
            append(bytes, start, i - start)
            if (!overflow && pending.size() >= 3) parse(pending.toByteArray())
            pending.reset()
            overflow = false
            start = i + 1
        }
        append(bytes, start, count - start)
    }

    private fun append(bytes: ByteArray, start: Int, length: Int) {
        if (pending.size() + length > 4 * 1024 * 1024) overflow = true
        if (!overflow) pending.write(bytes, start, length)
    }

    private fun parse(frame: ByteArray) {
        if (frame[0] != 'U'.code.toByte() || frame[1] != '1'.code.toByte()) return
        val kind = frame[2].toInt().toChar()
        if (kind == 'R' && frame.size == 3) return receive(kind, null, null)
        val id = when (kind) {
            'P', 'D' -> {
                if (frame.size < 35) return
                String(frame, 3, 32, Charsets.US_ASCII).takeIf(tokenFormat::matches) ?: return
            }
            'T' -> null
            else -> return
        }
        if (kind == 'D') {
            if (frame.size == 35) receive(kind, id, null)
            return
        }
        val offset = if (id == null) 3 else 35
        val data = try {
            Base64.decode(frame, offset, frame.size - offset, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            return
        }
        if (data.isNotEmpty()) receive(kind, id, data)
    }
}
