package de.dermogga.hubridge.backend

/**
 * What the head unit talks to. Topic and procedure names are without the "com.spotify." prefix,
 * e.g. topic "current_track", procedure "skip_next".
 */
interface Backend {
    /** Current value of a topic, or null if we don't publish this topic. */
    fun topicValue(topic: String): Map<String, Any?>?

    /**
     * Handle a call. Return the result dict (often empty).
     * Throw [UnsupportedCall] for unknown procedures, [CallFailed] for errors.
     */
    fun call(procedure: String, args: Map<String, Any?>): Map<String, Any?>

    /** Set by the session: call it with a topic name when its value changed. */
    var onTopicChanged: ((String) -> Unit)?

    /** Head unit info from HELLO (name, image sizes, ...). */
    fun onHeadUnitConnected(info: Map<String, Any?>) {}

    fun onHeadUnitDisconnected() {}

    /** Release resources when the service stops. */
    fun close() {}
}

class UnsupportedCall(procedure: String) : Exception(procedure)

class CallFailed(val errorUri: String, message: String) : Exception(message)
