package de.dermogga.hubridge.backend

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import java.io.ByteArrayOutputStream

/**
 * M5a test backend: made-up tracks and lists, no Spotify involved.
 * Lets us check in the car that the head unit accepts our phone as "Spotify" and that
 * every button reaches us (they all show up in the log).
 */
class FakeBackend(private val log: (String) -> Unit) : Backend {

    override var onTopicChanged: ((String) -> Unit)? = null

    private data class Track(val title: String, val artist: String, val album: String, val durationMs: Long, val color: Int)

    private val tracks = listOf(
        Track("Bridge Test One", "Head Unit Bridge", "Fake Album A", 185_000, Color.rgb(30, 215, 96)),
        Track("Second Fake Song", "The Placeholders", "Fake Album B", 203_000, Color.rgb(220, 60, 60)),
        Track("Number Three", "Lorem Ipsum Band", "Fake Album C", 171_000, Color.rgb(60, 100, 220)),
    )

    private var index = 0
    private var playing = true
    private var positionMs = 0L
    private var positionAt = SystemClock.elapsedRealtime()
    private var shuffle = false
    private var repeat = 2          // 0 off, 1 track, 2 context
    private val saved = HashSet<Int>()
    private var contextTitle = "Fake Playlist"
    private var contextUri = "spotify:playlist:fake0"
    private var imageSize = 200

    private val track get() = tracks[index]
    private fun trackUri(i: Int = index) = "spotify:track:fake$i"
    private fun imageId(i: Int = index) = "spotify:image:fake$i"

    private fun elapsed(): Long {
        val now = SystemClock.elapsedRealtime()
        val p = if (playing) positionMs + (now - positionAt) else positionMs
        return p.coerceAtMost(track.durationMs)
    }

    private fun setPosition(ms: Long) {
        positionMs = ms.coerceIn(0, track.durationMs)
        positionAt = SystemClock.elapsedRealtime()
    }

    override fun onHeadUnitConnected(info: Map<String, Any?>) {
        log("Head unit: ${info["name"]} (protocol ${info["protocol_version"]}, image ${info["default_image_width"]}px ${info["image_type"]})")
        (info["default_image_width"] as? Number)?.let { imageSize = it.toInt() }
    }

    override fun topicValue(topic: String): Map<String, Any?>? = when (topic) {
        "player_state" -> playerState()
        "current_track" -> currentTrack()
        "current_context" -> currentContext()
        "playback_speed" -> mapOf("playback_speed" to if (playing) 1 else 0)
        "shuffle" -> mapOf("shuffle" to shuffle)
        "repeat" -> mapOf("repeat" to repeat)
        "saved" -> mapOf("can_save" to true, "saved" to (index in saved), "uri" to trackUri())
        "rating" -> mapOf("rating" to 0)
        "status" -> mapOf("code" to 0, "short_text" to "", "long_text" to "")
        "track_elapsed" -> trackElapsed()
        else -> null   // e.g. "alert", "list:spotify": no initial event (like Spotify)
    }

    private fun currentTrack(): Map<String, Any?> = linkedMapOf(
        "album" to mapOf("name" to track.album, "type" to "album", "uri" to "spotify:album:fake$index"),
        "artist" to mapOf("name" to track.artist, "type" to "artist", "uri" to "spotify:artist:fake$index"),
        "can_mute" to false,
        "can_pause" to true,
        "can_peek_next" to false,
        "can_peek_prev" to false,
        "can_rate" to false,
        "can_resume" to true,
        "can_save" to true,
        "can_seek" to true,          // Spotify sent false; test whether the Kenwood offers seeking then
        "can_show_more_albums" to false,
        "can_skip_next" to true,
        "can_skip_prev" to true,
        "can_start_radio" to true,
        "duration_ms" to track.durationMs,
        "image_id" to imageId(),
        "name" to track.title,
        "rated" to 0,
        "saved" to (index in saved),
        "track_number" to index + 1,
        "type" to "track",
        "uri" to trackUri(),
    )

    private fun currentContext(): Map<String, Any?> = linkedMapOf(
        "can_repeat_context" to true,
        "can_repeat_track" to true,
        "can_shuffle" to true,
        "id" to contextUri,
        "repeat_context" to (repeat == 2),
        "repeat_track" to (repeat == 1),
        "shuffle" to shuffle,
        "subtitle" to "Wiedergabe aus Playlist",
        "title" to contextTitle,
        "type" to "playlist",
        "uri" to contextUri,
    )

    private fun trackElapsed(): Map<String, Any?> {
        val e = elapsed()
        return mapOf(
            "duration_ms" to track.durationMs,
            "elapsed_time" to e,
            "percentage" to (e * 100 / track.durationMs).toInt(),
        )
    }

    private fun playerState(): Map<String, Any?> = mapOf(
        "track" to currentTrack(),
        "is_paused" to !playing,
        "playback_speed" to if (playing) 1.0 else 0.0,
        "playback_position" to elapsed(),
    )

    override fun call(procedure: String, args: Map<String, Any?>): Map<String, Any?> {
        when (procedure) {
            "get_image", "get_thumbnail_image" -> return image(args)
            "get_recommended_root_items" -> return listResult(rootItems(), 0, 50)
            "get_children_of_item" -> return children(args)
        }
        if (procedure.startsWith("get_")) {
            return topicValue(procedure.removePrefix("get_")) ?: throw UnsupportedCall(procedure)
        }
        log("Button/command: $procedure $args")
        when (procedure) {
            "set_playback_speed" -> {
                val speed = (args["playback_speed"] as? Number)?.toDouble() ?: 1.0
                setPosition(elapsed())
                playing = speed > 0
                changed("playback_speed", "current_track")
            }
            "play", "resume" -> { setPosition(elapsed()); playing = true; changed("playback_speed") }
            "pause" -> { setPosition(elapsed()); playing = false; changed("playback_speed") }
            "skip_next" -> skipTo((index + 1) % tracks.size)
            "skip_previous" -> if (elapsed() > 3000) { setPosition(0); changed("current_track") } else skipTo((index + tracks.size - 1) % tracks.size)
            "set_playback_position" -> {
                (args["position_ms"] as? Number ?: args["position"] as? Number)?.let { setPosition(it.toLong()) }
                changed("current_track")
            }
            "seek_to_relative_position" -> {
                val d = (args["value"] as? Number ?: args["position_ms"] as? Number)?.toLong() ?: 0
                setPosition(elapsed() + d)
                changed("current_track")
            }
            "set_shuffle" -> { shuffle = args["shuffle"] == true; changed("shuffle", "current_context") }
            "toggle_shuffle" -> { shuffle = !shuffle; changed("shuffle", "current_context") }
            "set_repeat" -> { repeat = (args["repeat"] as? Number)?.toInt() ?: 0; changed("repeat", "current_context") }
            "toggle_repeat" -> { repeat = (repeat + 1) % 3; changed("repeat", "current_context") }
            "set_saved" -> {
                if (args["saved"] == true) saved.add(index) else saved.remove(index)
                changed("saved", "current_track")
            }
            "start_radio" -> { contextTitle = "Radio: ${track.title}"; contextUri = "spotify:radio:fake"; changed("current_context") }
            "play_item", "play_uri", "play_spotify_uri" -> {
                val id = (args["id"] ?: args["uri"])?.toString() ?: ""
                contextUri = id
                contextTitle = fakeTitleFor(id)
                skipTo(0)
                playing = true
                changed("current_context", "playback_speed")
            }
            "set_rating", "log_message", "set_volume", "increase_volume", "decrease_volume" -> {}
            else -> throw UnsupportedCall(procedure)
        }
        return emptyMap()
    }

    private fun skipTo(i: Int) {
        index = i
        setPosition(0)
        changed("current_track", "saved")
    }

    private fun changed(vararg topics: String) {
        for (t in topics) onTopicChanged?.invoke(t)
    }

    // ---- browsing ----

    private fun item(id: String, title: String, subtitle: String = "", playable: Boolean, children: Boolean, image: String = "") =
        linkedMapOf(
            "available_offline" to false,
            "has_children" to children,
            "id" to id,
            "image_id" to image,
            "metadata" to emptyMap<String, Any>(),
            "playable" to playable,
            "subtitle" to subtitle,
            "title" to title,
            "uri" to id,
        )

    private fun rootItems() = listOf(
        item("com.spotify.inter-app.home", "Start (Test)", playable = false, children = true),
        item("com.spotify.recently-played", "Zuletzt gespielt (Test)", playable = false, children = true),
        item("com.spotify.your-library", "Bibliothek (Test)", playable = false, children = true),
    )

    private fun children(args: Map<String, Any?>): Map<String, Any?> {
        val parent = args["parent_id"]?.toString() ?: ""
        val offset = (args["offset"] as? Number)?.toInt() ?: 0
        val limit = (args["limit"] as? Number)?.toInt() ?: 30
        val all = when (parent) {
            "com.spotify.your-library" -> listOf(
                item("com.spotify.your-playlists", "Playlists", playable = false, children = true),
                item("com.spotify.your-albums", "Alben", playable = false, children = true),
            )
            "com.spotify.your-playlists" -> (1..40).map { item("spotify:playlist:fake$it", "Test-Playlist $it", playable = true, children = false, image = "spotify:image:list$it") }
            "com.spotify.your-albums" -> (1..5).map { item("spotify:album:fakeA$it", "Test-Album $it", "Fake Artist", playable = true, children = false, image = "spotify:image:list$it") }
            else -> (1..8).map { item("spotify:playlist:fake${parent.hashCode()}_$it", "Eintrag $it", parent.substringAfterLast('.'), playable = true, children = false, image = "spotify:image:list$it") }
        }
        return listResult(all, offset, limit)
    }

    private fun listResult(all: List<Map<String, Any?>>, offset: Int, limit: Int): Map<String, Any?> = linkedMapOf(
        "items" to all.drop(offset).take(limit),
        "limit" to limit,
        "offset" to offset,
        "total" to all.size,
    )

    private fun fakeTitleFor(id: String) = when {
        id.startsWith("spotify:playlist:fake") -> "Test-Playlist " + id.removePrefix("spotify:playlist:fake")
        else -> id
    }

    // ---- images ----

    private val imageCache = HashMap<String, ByteArray>()

    private fun image(args: Map<String, Any?>): Map<String, Any?> {
        val id = args["id"]?.toString() ?: ""
        val size = ((args["width"] ?: args["height"]) as? Number)?.toInt() ?: imageSize
        val jpeg = imageCache.getOrPut("$id@$size") { renderImage(id, size) }
        return linkedMapOf("height" to size, "image_data" to jpeg, "width" to size)
    }

    private fun renderImage(id: String, size: Int): ByteArray {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val n = id.substringAfterLast("fake", "").toIntOrNull()
        c.drawColor(if (n != null && n in tracks.indices) tracks[n].color else Color.rgb(80 + (id.hashCode() and 0x7F), 80, 120))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = size / 5f }
        c.drawText("HU", size / 2f, size * 0.45f, p)
        p.textSize = size / 8f
        c.drawText("Bridge", size / 2f, size * 0.68f, p)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
