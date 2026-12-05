package de.dermogga.hubridge.protocol

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Reliable message link over framing B, same rules as Spotify 8.6.98:
 * - one data frame in flight; seq alternates 0/1
 * - the receiver ACKs every data frame with the *next expected* seq (1 - seq)
 * - resend after clamp(len / 35000 * 5000 ms, 750, 5000); give up a message after 5 sends
 */
class FramedLink(
    private val input: InputStream,
    private val output: OutputStream,
    private val log: (String) -> Unit,
) {
    var onMessage: ((ByteArray) -> Unit)? = null
    var onClosed: (() -> Unit)? = null

    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "rfcomm-tx") }
    private val queue = ArrayDeque<ByteArray>()
    private var txSeq = 0
    private var inFlight: ByteArray? = null
    private var tries = 0
    private var timer: ScheduledFuture<*>? = null

    private var lastRxSeq = -1
    private var lastRxPayload: ByteArray? = null

    private val closedFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    private val closed get() = closedFlag.get()

    /** Executor calls after close() must not throw (they would kill the calling thread/app). */
    private fun post(r: () -> Unit) {
        try { exec.execute(r) } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    fun start() {
        thread(name = "rfcomm-rx", isDaemon = true) { readLoop() }
    }

    fun send(payload: ByteArray) {
        if (closed) return
        post {
            queue.addLast(payload)
            if (queue.size >= 10 && queue.size % 10 == 0) log("TX queue backlog: ${queue.size} messages waiting")
            if (inFlight == null) sendNext()
        }
    }

    fun close() {
        if (!closedFlag.compareAndSet(false, true)) return   // TX and RX may both fail at once
        try { input.close() } catch (_: IOException) {}
        try { output.close() } catch (_: IOException) {}
        exec.shutdownNow()
        onClosed?.invoke()
    }

    private fun sendNext() {
        val p = queue.pollFirst() ?: return
        inFlight = p
        tries = 0
        transmit()
    }

    private fun transmit() {
        val p = inFlight ?: return
        if (tries >= 5) {
            log("TX: message not ACKed after 5 tries, dropping (${p.size} bytes)")
            inFlight = null
            sendNext()
            return
        }
        if (!write(Framing.encode(Framing.TYPE_DATA, txSeq, p))) return
        tries++
        val timeout = (p.size / 35000.0 * 5000.0).toLong().coerceIn(750L, 5000L)
        timer = try { exec.schedule({ transmit() }, timeout, TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.RejectedExecutionException) { null }
    }

    private fun onAck(seq: Int) {
        post {
            if (inFlight == null || seq == txSeq) {
                log("RX: ACK ignored (in flight=${inFlight != null}, txSeq=$txSeq, ack=$seq)")
                return@post
            }
            timer?.cancel(false)
            timer = null
            txSeq = seq
            inFlight = null
            sendNext()
        }
    }

    private fun write(bytes: ByteArray): Boolean {
        return try {
            synchronized(output) {
                output.write(bytes)
                output.flush()
            }
            true
        } catch (e: IOException) {
            log("TX error: ${e.message}")
            close()
            false
        }
    }

    private fun readLoop() {
        val deframer = Framing.Deframer()
        val buf = ByteArray(4096)
        try {
            while (!closed) {
                val n = input.read(buf)
                if (n < 0) break
                deframer.feed(buf, n) { f -> onFrame(f) }
            }
        } catch (e: IOException) {
            if (!closed) log("RX closed: ${e.message}")
        }
        close()
    }

    private fun onFrame(f: Framing.Frame) {
        if (!f.crcOk) {
            log("RX: bad CRC/length, frame dropped (type=${f.type} seq=${f.seq})")
            return
        }
        when (f.type) {
            Framing.TYPE_DATA -> {
                write(Framing.encode(Framing.TYPE_ACK, if (f.seq == 0) 1 else 0, ByteArray(0)))
                // Our ACK may have been lost and the peer resent the same frame: deliver once.
                if (f.seq == lastRxSeq && lastRxPayload?.contentEquals(f.payload) == true) {
                    log("RX: duplicate frame seq=${f.seq} ignored")
                    return
                }
                lastRxSeq = f.seq
                lastRxPayload = f.payload
                onMessage?.invoke(f.payload)
            }
            Framing.TYPE_ACK -> onAck(f.seq)
            else -> log("RX: unknown frame type ${f.type}")
        }
    }
}
