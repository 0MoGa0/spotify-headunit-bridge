package de.dermogga.hubridge.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Minimal MessagePack codec for the WAMP messages.
 * Kotlin side: null, Boolean, Int/Long, Float/Double, String, ByteArray, List<*>, Map<String, *>.
 * Decoded integers are Long, floats are Double, maps are LinkedHashMap<String, Any?>.
 */
object MsgPack {

    fun pack(value: Any?): ByteArray = ByteArrayOutputStream().also { write(it, value) }.toByteArray()

    fun unpack(bytes: ByteArray): Any? = Reader(ByteBuffer.wrap(bytes)).read()

    // ---- encoder ----

    private fun write(o: ByteArrayOutputStream, v: Any?) {
        when (v) {
            null -> o.write(0xC0)
            is Boolean -> o.write(if (v) 0xC3 else 0xC2)
            is Byte, is Short, is Int, is Long -> writeLong(o, (v as Number).toLong())
            is Float -> { o.write(0xCA); be(o, v.toRawBits().toLong(), 4) }
            is Double -> { o.write(0xCB); be(o, v.toRawBits(), 8) }
            is String -> {
                val b = v.toByteArray(Charsets.UTF_8)
                when {
                    b.size < 32 -> o.write(0xA0 or b.size)
                    b.size < 0x100 -> { o.write(0xD9); o.write(b.size) }
                    b.size < 0x10000 -> { o.write(0xDA); be(o, b.size.toLong(), 2) }
                    else -> { o.write(0xDB); be(o, b.size.toLong(), 4) }
                }
                o.write(b)
            }
            is ByteArray -> {
                when {
                    v.size < 0x100 -> { o.write(0xC4); o.write(v.size) }
                    v.size < 0x10000 -> { o.write(0xC5); be(o, v.size.toLong(), 2) }
                    else -> { o.write(0xC6); be(o, v.size.toLong(), 4) }
                }
                o.write(v)
            }
            is Map<*, *> -> {
                header(o, v.size, 0x80, 0xDE, 0xDF)
                for ((k, x) in v) { write(o, k.toString()); write(o, x) }
            }
            is Collection<*> -> {
                header(o, v.size, 0x90, 0xDC, 0xDD)
                for (x in v) write(o, x)
            }
            is Array<*> -> write(o, v.toList())
            else -> write(o, v.toString())
        }
    }

    private fun header(o: ByteArrayOutputStream, n: Int, fix: Int, c16: Int, c32: Int) {
        when {
            n < 16 -> o.write(fix or n)
            n < 0x10000 -> { o.write(c16); be(o, n.toLong(), 2) }
            else -> { o.write(c32); be(o, n.toLong(), 4) }
        }
    }

    private fun writeLong(o: ByteArrayOutputStream, n: Long) {
        when {
            n in 0..127 -> o.write(n.toInt())
            n in -32..-1 -> o.write((n and 0xFF).toInt())
            n in 0..0xFF -> { o.write(0xCC); o.write(n.toInt()) }
            n in 0..0xFFFF -> { o.write(0xCD); be(o, n, 2) }
            n in 0..0xFFFFFFFFL -> { o.write(0xCE); be(o, n, 4) }
            n > 0 -> { o.write(0xCF); be(o, n, 8) }
            n >= Byte.MIN_VALUE -> { o.write(0xD0); o.write((n and 0xFF).toInt()) }
            n >= Short.MIN_VALUE -> { o.write(0xD1); be(o, n, 2) }
            n >= Int.MIN_VALUE -> { o.write(0xD2); be(o, n, 4) }
            else -> { o.write(0xD3); be(o, n, 8) }
        }
    }

    private fun be(o: ByteArrayOutputStream, v: Long, bytes: Int) {
        for (i in bytes - 1 downTo 0) o.write(((v ushr (8 * i)) and 0xFF).toInt())
    }

    // ---- decoder ----

    private class Reader(val b: ByteBuffer) {
        fun read(): Any? {
            val t = b.get().toInt() and 0xFF
            return when {
                t <= 0x7F -> t.toLong()
                t in 0x80..0x8F -> map(t and 0x0F)
                t in 0x90..0x9F -> list(t and 0x0F)
                t in 0xA0..0xBF -> str(t and 0x1F)
                t >= 0xE0 -> (t - 256).toLong()
                else -> when (t) {
                    0xC0 -> null
                    0xC2 -> false
                    0xC3 -> true
                    0xC4 -> bin(u8())
                    0xC5 -> bin(u16())
                    0xC6 -> bin(u32())
                    0xC7 -> { val n = u8(); b.get(); bin(n) }   // ext: return raw data
                    0xC8 -> { val n = u16(); b.get(); bin(n) }
                    0xC9 -> { val n = u32(); b.get(); bin(n) }
                    0xCA -> b.float.toDouble()
                    0xCB -> b.double
                    0xCC -> u8().toLong()
                    0xCD -> u16().toLong()
                    0xCE -> b.int.toLong() and 0xFFFFFFFFL
                    0xCF -> b.long
                    0xD0 -> b.get().toLong()
                    0xD1 -> b.short.toLong()
                    0xD2 -> b.int.toLong()
                    0xD3 -> b.long
                    0xD4 -> { b.get(); bin(1) }
                    0xD5 -> { b.get(); bin(2) }
                    0xD6 -> { b.get(); bin(4) }
                    0xD7 -> { b.get(); bin(8) }
                    0xD8 -> { b.get(); bin(16) }
                    0xD9 -> str(u8())
                    0xDA -> str(u16())
                    0xDB -> str(u32())
                    0xDC -> list(u16())
                    0xDD -> list(u32())
                    0xDE -> map(u16())
                    0xDF -> map(u32())
                    else -> throw IllegalArgumentException("bad msgpack type 0x" + t.toString(16))
                }
            }
        }

        fun u8() = b.get().toInt() and 0xFF
        fun u16() = b.short.toInt() and 0xFFFF
        fun u32() = b.int
        fun bin(n: Int) = ByteArray(n).also { b.get(it) }
        fun str(n: Int) = String(bin(n), Charsets.UTF_8)
        fun list(n: Int): List<Any?> = ArrayList<Any?>(n).apply { repeat(n) { add(read()) } }
        fun map(n: Int): Map<String, Any?> =
            LinkedHashMap<String, Any?>(n).apply { repeat(n) { put(read().toString(), read()) } }
    }
}
