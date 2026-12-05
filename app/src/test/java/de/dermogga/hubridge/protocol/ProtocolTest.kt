package de.dermogga.hubridge.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class ProtocolTest {

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    @Test
    fun ackFramesMatchCapture() {
        // Seen in the M1 capture.
        assertEquals("7e010100000000e1e17c", Framing.encode(Framing.TYPE_ACK, 1, ByteArray(0)).toHex())
        assertEquals("7e0100000000004bb07c", Framing.encode(Framing.TYPE_ACK, 0, ByteArray(0)).toHex())
    }

    @Test
    fun escapingRoundTrip() {
        val payload = ByteArray(300) { (it % 256).toByte() } + byteArrayOf(0x7C, 0x7D, 0x7E)
        val frame = Framing.encode(Framing.TYPE_DATA, 1, payload)
        val got = mutableListOf<Framing.Frame>()
        Framing.Deframer().feed(frame, frame.size) { got += it }
        assertEquals(1, got.size)
        assertTrue(got[0].crcOk)
        assertArrayEquals(payload, got[0].payload)
    }

    @Test
    fun msgPackRoundTrip() {
        val v = listOf(36L, 1L, 2L, mapOf<String, Any?>(), listOf<Any?>(),
            mapOf("a" to "ü€", "n" to -5L, "big" to 70000L, "d" to 1.5, "b" to true, "x" to null, "bin" to byteArrayOf(1, 2)))
        val back = MsgPack.unpack(MsgPack.pack(v)) as List<*>
        assertEquals(v.subList(0, 5), back.subList(0, 5))
        val m = back[5] as Map<*, *>
        assertEquals("ü€", m["a"]); assertEquals(-5L, m["n"]); assertEquals(70000L, m["big"])
        assertArrayEquals(byteArrayOf(1, 2), m["bin"] as ByteArray)
    }

    /**
     * Byte-exact check against real traffic (fixtures are generated locally from the captures and
     * never committed). Every frame the phone sent must decode and re-encode to the same bytes.
     */
    @Test
    fun capturedPhoneStreamsReencodeExactly() {
        val dir = File("../captures/fixtures")
        val files = dir.listFiles { f -> f.name.endsWith("_phone.hex") }.orEmpty()
        assumeTrue("no capture fixtures", files.isNotEmpty())
        for (f in files) {
            val stream = hex(f.readText().trim())
            val out = ByteArrayOutputStream()
            var frames = 0
            Framing.Deframer().feed(stream, stream.size) { fr ->
                assertTrue("CRC in ${f.name}", fr.crcOk)
                val payload = if (fr.type == Framing.TYPE_DATA) MsgPack.pack(MsgPack.unpack(fr.payload)) else fr.payload
                out.write(Framing.encode(fr.type, fr.seq, payload))
                frames++
            }
            assertTrue(frames > 50)
            assertEquals("re-encoded stream differs in ${f.name}", stream.toHex(), out.toByteArray().toHex())
        }
    }

    @Test
    fun capturedHeadUnitStreamsDecode() {
        val files = File("../captures/fixtures").listFiles { f -> f.name.endsWith("_hu.hex") }.orEmpty()
        assumeTrue("no capture fixtures", files.isNotEmpty())
        for (f in files) {
            val stream = hex(f.readText().trim())
            var data = 0
            Framing.Deframer().feed(stream, stream.size) { fr ->
                assertTrue(fr.crcOk)
                if (fr.type == Framing.TYPE_DATA) { assertTrue(MsgPack.unpack(fr.payload) is List<*>); data++ }
            }
            assertTrue(data > 20)
        }
    }

    @Test
    fun concurrentCloseRunsOnClosedOnceAndSendAfterCloseIsSafe() {
        val input = java.io.PipedInputStream(java.io.PipedOutputStream())
        val link = FramedLink(input, java.io.ByteArrayOutputStream()) { }
        val calls = java.util.concurrent.atomic.AtomicInteger()
        link.onClosed = { calls.incrementAndGet() }
        val threads = (1..8).map { Thread { link.close() } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        link.send(byteArrayOf(1, 2, 3))   // must not throw
        assertEquals(1, calls.get())
    }
}
