package de.dermogga.hubridge.protocol

import java.io.ByteArrayOutputStream

/**
 * "Framing B" of the Spotify head-unit link (see docs/PROTOCOL.md):
 *
 *   0x7E | type | seq | escaped( int32 BE length | payload | uint16 BE crc ) | 0x7C
 *
 * type 0 = data, type 1 = ACK. 0x7C/0x7D/0x7E inside the escaped part become 0x7D, b - 0x20.
 * CRC is computed over type, seq, length and payload (unescaped).
 */
object Framing {
    const val START: Int = 0x7E
    const val END: Int = 0x7C
    const val ESC: Int = 0x7D

    const val TYPE_DATA = 0
    const val TYPE_ACK = 1

    class Frame(val type: Int, val seq: Int, val payload: ByteArray, val crcOk: Boolean)

    fun crcUpdate(crcIn: Int, b: Int): Int {
        var crc = ((crcIn shl 8) or (crcIn ushr 8)) and 0xFFFF
        crc = crc xor (b and 0xFF)
        crc = crc xor ((crc and 0xFF) shr 4)
        crc = crc xor ((crc shl 12) and 0xFFFF)
        crc = crc xor (((crc and 0xFF) shl 5) and 0xFFFF)
        return crc
    }

    fun encode(type: Int, seq: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 16)
        var crc = 0xFFFF
        out.write(START)
        out.write(type); crc = crcUpdate(crc, type)
        out.write(seq); crc = crcUpdate(crc, seq)

        fun putEscaped(b: Int) {
            val v = b and 0xFF
            crc = crcUpdate(crc, v)
            if (v == START || v == END || v == ESC) {
                out.write(ESC); out.write(v - 0x20)
            } else {
                out.write(v)
            }
        }

        val len = payload.size
        putEscaped(len ushr 24); putEscaped(len ushr 16); putEscaped(len ushr 8); putEscaped(len)
        for (b in payload) putEscaped(b.toInt())
        // The CRC bytes themselves are escaped but must not change the CRC we send.
        val c = crc
        val hi = (c ushr 8) and 0xFF
        val lo = c and 0xFF
        for (v in intArrayOf(hi, lo)) {
            if (v == START || v == END || v == ESC) {
                out.write(ESC); out.write(v - 0x20)
            } else out.write(v)
        }
        out.write(END)
        return out.toByteArray()
    }

    /** Streaming parser; feed raw bytes, get complete frames back. */
    class Deframer(private val maxFrame: Int = 400_000) {
        private var inFrame = false
        private var escape = false
        private val buf = ByteArrayOutputStream()

        fun feed(data: ByteArray, len: Int, sink: (Frame) -> Unit) {
            for (i in 0 until len) {
                val b = data[i].toInt() and 0xFF
                if (!inFrame) {
                    if (b == START) {
                        inFrame = true; escape = false; buf.reset()
                    }
                    continue
                }
                when {
                    b == END -> {
                        inFrame = false
                        parse(buf.toByteArray())?.let(sink)
                    }
                    b == START -> { // unexpected restart: drop partial frame
                        buf.reset(); escape = false
                    }
                    escape -> { buf.write((b + 0x20) and 0xFF); escape = false }
                    b == ESC -> escape = true
                    else -> buf.write(b)
                }
                if (buf.size() > maxFrame) { inFrame = false; buf.reset() }
            }
        }

        private fun parse(raw: ByteArray): Frame? {
            if (raw.size < 8) return null
            val type = raw[0].toInt() and 0xFF
            val seq = raw[1].toInt() and 0xFF
            val len = ((raw[2].toInt() and 0xFF) shl 24) or ((raw[3].toInt() and 0xFF) shl 16) or
                ((raw[4].toInt() and 0xFF) shl 8) or (raw[5].toInt() and 0xFF)
            if (len < 0 || 6 + len + 2 != raw.size) return Frame(type, seq, ByteArray(0), false)
            var crc = 0xFFFF
            for (i in 0 until 6 + len) crc = crcUpdate(crc, raw[i].toInt())
            val rx = ((raw[6 + len].toInt() and 0xFF) shl 8) or (raw[7 + len].toInt() and 0xFF)
            return Frame(type, seq, raw.copyOfRange(6, 6 + len), crc == rx)
        }
    }
}
