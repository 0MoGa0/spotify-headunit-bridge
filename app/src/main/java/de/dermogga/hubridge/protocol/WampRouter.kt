package de.dermogga.hubridge.protocol

import de.dermogga.hubridge.backend.Backend
import de.dermogga.hubridge.backend.CallFailed
import de.dermogga.hubridge.backend.UnsupportedCall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Phone side of the session: a tiny WAMP router that behaves like Spotify 8.6.98 did
 * (see docs/PROTOCOL.md, "Handshake (as seen)").
 */
class WampRouter(
    private val link: FramedLink,
    private val backend: Backend,
    private val log: (String) -> Unit,
) {
    private companion object {
        const val HELLO = 1; const val WELCOME = 2; const val ABORT = 3; const val CHALLENGE = 4
        const val AUTHENTICATE = 5; const val GOODBYE = 6; const val ERROR = 8
        const val SUBSCRIBE = 32; const val SUBSCRIBED = 33; const val UNSUBSCRIBE = 34
        const val UNSUBSCRIBED = 35; const val EVENT = 36; const val CALL = 48; const val RESULT = 50

        const val PREFIX = "com.spotify."
        const val APP_VERSION = "8.6.98.900"
    }

    /** Everything runs on this thread: incoming messages and backend change notifications. */
    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "wamp") }
    private val pendingTopics = HashSet<String>()

    /** Slow calls (network/App Remote) run here so they never block buttons and polling. */
    private val slowExec = Executors.newSingleThreadExecutor { r -> Thread(r, "wamp-slow") }
    private val slowProcedures = setOf(
        "get_image", "get_thumbnail_image", "get_recommended_root_items", "get_children_of_item",
        "play_item", "play_uri", "play_spotify_uri", "set_saved", "start_radio",
    )

    private fun post(r: () -> Unit) {
        try { exec.execute(r) } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    private var authenticated = false
    private var nextSubId = 1L
    private var nextPubId = 1L
    private val subs = LinkedHashMap<Long, String>()   // subId -> full topic

    fun start() {
        link.onMessage = { bytes -> post { handle(bytes) } }
        link.onClosed = {
            post {
                log("Session closed")
                backend.onTopicChanged = null
                backend.onHeadUnitDisconnected()
            }
            exec.shutdown()
            slowExec.shutdownNow()
        }
        // Coalesce bursts (Spotify sends several updates per change): one event per topic per 100 ms.
        backend.onTopicChanged = { topic ->
            post {
                if (pendingTopics.add(topic)) {
                    try { exec.schedule({ pendingTopics.remove(topic); publish(topic) }, 100, TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.RejectedExecutionException) {}
                }
            }
        }
        link.start()
    }

    private fun send(vararg msg: Any?) {
        log("→ " + describe(msg.toList()))
        link.send(MsgPack.pack(msg.toList()))
    }

    private fun handle(bytes: ByteArray) {
        val msg = try {
            MsgPack.unpack(bytes) as List<*>
        } catch (e: Exception) {
            log("← undecodable message: ${e.message}")
            return
        }
        log("← " + describe(msg))
        try {
            when ((msg[0] as Number).toInt()) {
                HELLO -> onHello(msg)
                AUTHENTICATE -> onAuthenticate()
                SUBSCRIBE -> onSubscribe(msg)
                UNSUBSCRIBE -> onUnsubscribe(msg)
                CALL -> onCall(msg)
                GOODBYE -> {
                    send(GOODBYE, emptyMap<String, Any>(), "wamp.error.goodbye_and_out")
                    link.close()
                }
                else -> log("No handler for WAMP message ${msg[0]}")
            }
        } catch (e: Exception) {
            log("Error handling message: $e")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun onHello(msg: List<*>) {
        val details = msg.getOrNull(2) as? Map<String, Any?> ?: emptyMap()
        val info = details["info"] as? Map<String, Any?> ?: emptyMap()
        backend.onHeadUnitConnected(info)
        val methods = details["authmethods"] as? List<*> ?: emptyList<Any>()
        if (methods.isEmpty()) {
            welcome()
            return
        }
        if (methods[0] != "wampcra") {
            send(ABORT, mapOf("message" to "Unsupported authentication method"), "wamp.error")
            return
        }
        val authid = details["authid"]?.toString() ?: ""
        val local = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())
        // Same field order as Spotify's Jackson output.
        val challenge = "{\"authid\":\"$authid\",\"authmethod\":\"wampcra\",\"authprovider\":\"spotify\"," +
            "\"authrole\":\"app\",\"nonce\":\"dummy_nonce\",\"session\":0,\"timestamp\":\"$local\"}"
        send(CHALLENGE, "wampcra", mapOf("challenge" to challenge))
    }

    private fun onAuthenticate() {
        // Spotify only checked that the signature is non-empty. We accept anything.
        welcome()
    }

    private fun welcome() {
        authenticated = true
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        send(
            WELCOME, 1L, mapOf(
                "app_version" to APP_VERSION,
                "date_time" to utc,
                "roles" to mapOf("broker" to emptyMap<String, Any>(), "dealer" to emptyMap<String, Any>()),
            )
        )
    }

    private fun onSubscribe(msg: List<*>) {
        val reqId = (msg[1] as Number).toLong()
        val topic = msg[3].toString()
        val short = topic.removePrefix(PREFIX)
        val value = backend.topicValue(short)
        if (value == null) {
            // Spotify answered unknown topics (e.g. "list:spotify") with subscription id 0.
            send(SUBSCRIBED, reqId, 0L)
            return
        }
        val subId = nextSubId++
        subs[subId] = topic
        send(SUBSCRIBED, reqId, subId)
        event(subId, value)
    }

    private fun onUnsubscribe(msg: List<*>) {
        val reqId = (msg[1] as Number).toLong()
        val subId = (msg[2] as Number).toLong()
        subs.remove(subId)
        send(UNSUBSCRIBED, reqId)
    }

    @Suppress("UNCHECKED_CAST")
    private fun onCall(msg: List<*>) {
        val reqId = (msg[1] as Number).toLong()
        val proc = msg[3].toString()
        val kwargs = msg.getOrNull(5) as? Map<String, Any?>
            ?: (msg.getOrNull(4) as? List<*>)?.firstOrNull() as? Map<String, Any?>
            ?: emptyMap()
        val short = proc.removePrefix(PREFIX)
        if (short in slowProcedures) {
            try { slowExec.execute { runCall(reqId, proc, short, kwargs) } } catch (_: java.util.concurrent.RejectedExecutionException) {}
        } else {
            runCall(reqId, proc, short, kwargs)
        }
    }

    private fun runCall(reqId: Long, proc: String, short: String, kwargs: Map<String, Any?>) {
        try {
            val result = backend.call(short, kwargs)
            send(RESULT, reqId, emptyMap<String, Any>(), result)
        } catch (e: UnsupportedCall) {
            send(ERROR, CALL, reqId, emptyMap<String, Any>(), "wamp.error.no_such_procedure")
        } catch (e: CallFailed) {
            send(ERROR, CALL, reqId, mapOf("message" to e.message), e.errorUri)
        } catch (e: Exception) {
            log("Call $proc failed: $e")
            send(ERROR, CALL, reqId, mapOf("message" to e.toString()), "wamp.error")
        }
    }

    private fun publish(shortTopic: String) {
        if (!authenticated) return
        val full = PREFIX + shortTopic
        val value = backend.topicValue(shortTopic) ?: return
        for ((subId, topic) in subs) if (topic == full) event(subId, value)
    }

    private fun event(subId: Long, payload: Map<String, Any?>) {
        send(EVENT, subId, nextPubId++, emptyMap<String, Any>(), emptyList<Any>(), payload)
    }

    private fun describe(v: Any?): String = when (v) {
        is ByteArray -> "<${v.size} bytes>"
        is String -> if (v.length > 120) "\"${v.take(120)}…\"" else "\"$v\""
        is Map<*, *> -> v.entries.joinToString(", ", "{", "}") { "${it.key}: ${describe(it.value)}" }
        is List<*> -> v.joinToString(", ", "[", "]") { describe(it) }
        else -> v.toString()
    }
}
