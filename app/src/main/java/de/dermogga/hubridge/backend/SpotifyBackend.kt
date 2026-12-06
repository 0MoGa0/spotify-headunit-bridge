package de.dermogga.hubridge.backend

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.RatingCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.view.KeyEvent
import de.dermogga.hubridge.R
import de.dermogga.hubridge.service.SessionListenerService

/**
 * Real backend: the Spotify app on this phone, via its MediaSession (state + controls) and
 * MediaBrowserService (browsing, if Spotify lets us in). See docs/PROTOCOL.md, "Mapping".
 *
 * Threads: MediaController callbacks run on the main thread; topicValue()/call() run on the
 * session's "wamp" thread.
 */
/** What Spotify is playing, for the app's UI (written by the backend, polled by the UI). */
data class NowPlaying(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean) {
    companion object {
        @Volatile var current: NowPlaying? = null
    }
}

class SpotifyBackend(private val context: Context, private val log: (String) -> Unit) : Backend {

    companion object {
        const val SPOTIFY = "com.spotify.music"
        private const val SPOTIFY_MEDIA_BUTTON_RECEIVER = "com.spotify.mediasession.mediasession.receiver.MediaButtonReceiver"
        private val RE_COLLECTION = Regex("collection|sammlung|heart|like|save|library", RegexOption.IGNORE_CASE)
        private val RE_REMOVE = Regex("remove|entfernen|unlike|unsave|delete", RegexOption.IGNORE_CASE)
        private val RE_RADIO = Regex("radio", RegexOption.IGNORE_CASE)
        private val RE_IMAGE_ID = Regex("spotify:image:[0-9A-Za-z]+")
    }

    override var onTopicChanged: ((String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val launcher = SpotifyLauncher(context, log)
    private val images = ImageStore(context, log)
    private val browser = SpotifyBrowser(context, log)
    private val remote = SpotifyRemote(context, log).also { r -> images.spotifyLoader = { id, size -> r.image(id, size) } }

    @Volatile private var controller: MediaControllerCompat? = null
    private var sessionToken: Any? = null
    @Volatile private var imageSize = 200
    @Volatile private var contextTitle: String? = null
    @Volatile private var contextUri: String? = null
    private var lastActionsDump = ""
    private val lastSent = HashMap<String, Any?>()   // main thread only

    private val msm = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, SessionListenerService::class.java)
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }
    private var listening = false

    // ---------------------------------------------------------------- lifecycle

    fun start() = main.post { attach() }

    override fun close() {
        NowPlaying.current = null
        main.post {
            if (listening) msm.removeOnActiveSessionsChangedListener(sessionsListener)
            listening = false
            controller?.unregisterCallback(callback)
            controller = null
        }
        browser.close()
        remote.close()
    }

    private fun attach() {
        if (listening) return
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, main)
            listening = true
            pick(msm.getActiveSessions(listenerComponent))
        } catch (e: SecurityException) {
            log("No notification access → cannot see Spotify. Grant it in the app, retrying in 10 s")
            main.postDelayed({ attach() }, 10_000)
        }
    }

    private fun pick(sessions: List<MediaController>?) {
        val s = sessions?.firstOrNull { it.packageName == SPOTIFY }
        if (s == null) {
            if (controller != null) {
                log("Spotify session gone")
                spotifyDied()
                controller?.unregisterCallback(callback)
                controller = null
                sessionToken = null
                md = null; st = null; artId = ""; NowPlaying.current = null
                notifyChanged(*ALL_TOPICS)
            }
            return
        }
        if (s.sessionToken == sessionToken) return
        controller?.unregisterCallback(callback)
        val c = MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(s.sessionToken))
        c.registerCallback(callback, main)
        controller = c
        sessionToken = s.sessionToken
        st = c.playbackState
        updateMetadata(c.metadata)
        log("Attached to Spotify session")
        dumpDiagnostics(c, force = true)
        maybeDeferredPlay()
        notifyChanged(*ALL_TOPICS)
    }

    private val ALL_TOPICS = arrayOf("current_track", "current_context", "playback_speed", "shuffle", "repeat", "saved", "status")

    private val callback = object : MediaControllerCompat.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadataCompat?) {
            updateMetadata(metadata)
            notifyChanged("current_track", "saved", "current_context")
        }
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            val prev = st
            st = state
            if (prev != null && state != null && kotlin.math.abs(state.position - extrapolate(prev)) > 2500) {
                // Restart/seek within the same track: the track itself is unchanged, but the head
                // unit only resyncs its clock on a current_track event.
                main.post { lastSent.remove("current_track") }
            }
            controller?.let { dumpDiagnostics(it, force = false) }
            maybeDeferredPlay()
            NowPlaying.current = NowPlaying.current?.copy(playing = isPlaying())
            notifyChanged("playback_speed", "current_track", "saved")
        }
        override fun onShuffleModeChanged(shuffleMode: Int) = notifyChanged("shuffle", "current_context")
        override fun onRepeatModeChanged(repeatMode: Int) = notifyChanged("repeat", "current_context")
        override fun onQueueTitleChanged(title: CharSequence?) = notifyChanged("current_context")
        override fun onSessionDestroyed() {
            log("Spotify session destroyed")
            spotifyDied()
            controller?.unregisterCallback(this)
            controller = null
            sessionToken = null
            md = null; st = null; artId = ""; NowPlaying.current = null
            notifyChanged(*ALL_TOPICS)
        }
    }

    /** Publish topics whose value actually changed (main thread). */
    private fun notifyChanged(vararg topics: String) {
        main.post {
            for (t in topics) {
                val v = try { topicValue(t) } catch (e: Exception) { null }
                if (lastSent.containsKey(t) && lastSent[t] == v) continue
                lastSent[t] = v
                onTopicChanged?.invoke(t)
            }
        }
    }

    override fun onHeadUnitDisconnected() {
        headUnitConnected = false
    }

    override fun onHeadUnitConnected(info: Map<String, Any?>) {
        (info["default_image_width"] as? Number)?.let { imageSize = it.toInt() }
        log("Head unit: ${info["name"]} (protocol ${info["protocol_version"]}, image ${imageSize}px ${info["image_type"]})")
        headUnitConnected = true
        main.post { lastSent.clear() }
        main.post {
            if (controller == null || !canPlay()) launcher.launch("head unit connected, Spotify not ready")
            else Thread({ remote.ensure() }, "app-remote-connect").start()
        }
    }

    // ---------------------------------------------------------------- state → topics

    // Cached from callbacks: reading controller.metadata unparcels a new Bitmap every time.
    @Volatile private var md: MediaMetadataCompat? = null
    @Volatile private var st: PlaybackStateCompat? = null
    @Volatile private var artId: String = ""
    /** Bumped when the real cover becomes available after we served a fallback (see [retryArt]). */
    @Volatile private var artRev = 0
    @Volatile private var artRetrying: String? = null
    @Volatile private var headUnitConnected = false

    private fun isPlaying(): Boolean {
        val s = st?.state ?: return false
        return s == PlaybackStateCompat.STATE_PLAYING || s == PlaybackStateCompat.STATE_BUFFERING ||
            s == PlaybackStateCompat.STATE_CONNECTING || s == PlaybackStateCompat.STATE_SKIPPING_TO_NEXT ||
            s == PlaybackStateCompat.STATE_SKIPPING_TO_PREVIOUS
    }

    private fun has(action: Long) = ((st?.actions ?: 0L) and action) != 0L

    private fun customAction(re: Regex): PlaybackStateCompat.CustomAction? =
        st?.customActions?.firstOrNull { re.containsMatchIn(it.action) || re.containsMatchIn(it.name.toString()) }

    private fun trackUri(): String {
        val id = md?.getString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID)
        return when {
            id == null -> "spotify:track:unknown"
            id.startsWith("spotify:") -> id
            else -> "spotify:track:" + Integer.toHexString(id.hashCode())
        }
    }

    /** Called on the main thread with every metadata update. Keeps one stable image id per track. */
    private fun updateMetadata(m: MediaMetadataCompat?) {
        md = m
        if (m == null) { artId = ""; NowPlaying.current = null; return }
        val bmp: Bitmap? = m.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
            ?: m.getBitmap(MediaMetadataCompat.METADATA_KEY_ART)
            ?: m.getBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON)
        val artUri = m.getString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI)
            ?: m.getString(MediaMetadataCompat.METADATA_KEY_ART_URI)
            ?: m.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI)
        // Spotify's art URI is content://…/spotify%3Aimage%3A<id>?… → use the real image id
        // (App Remote can load it in the size the head unit wants).
        val realId = artUri?.let { RE_IMAGE_ID.find(Uri.decode(it))?.value }
        val prevArt = artId
        artId = when {
            realId != null -> realId
            // No Spotify id: name our own id after the picture content, so the head unit
            // re-requests it when Spotify replaces its placeholder with the real cover.
            bmp != null -> "spotify:image:local" + Integer.toHexString(trackUri().hashCode()) + "_" + contentHash(bmp)
            else -> artUri ?: ""
        }
        if (artId != prevArt) artRev = 0
        NowPlaying.current = NowPlaying(
            m.getString(MediaMetadataCompat.METADATA_KEY_TITLE) ?: "",
            m.getString(MediaMetadataCompat.METADATA_KEY_ARTIST) ?: "",
            bmp, isPlaying(),
        )
        if (bmp != null && artId.isNotEmpty()) images.putBitmap(artId, bmp)
    }

    /**
     * The head unit asks for a cover only once per image id. After a cold start App Remote isn't
     * connected yet and Spotify's session bitmap is still its placeholder, so we may have served
     * a fallback. Keep trying in the background; once the real image loads, publish the track
     * again with a new id suffix ("#n") so the head unit fetches it.
     */
    private fun retryArt(id: String) {
        if (artRetrying == id) return
        artRetrying = id
        Thread({
            try {
                repeat(20) {
                    Thread.sleep(3000)
                    if (artId != id || !headUnitConnected) return@Thread
                    if (images.jpegFinal(id, imageSize).second) {
                        main.post {
                            if (artId == id) {
                                artRev++
                                log("Real cover loaded → republishing track (image rev $artRev)")
                                notifyChanged("current_track")
                            }
                        }
                        return@Thread
                    }
                }
            } finally {
                if (artRetrying == id) artRetrying = null
            }
        }, "art-retry").start()
    }

    private fun contentHash(b: Bitmap): String {
        var h = 17
        for (y in 0 until 4) for (x in 0 until 4) {
            h = h * 31 + b.getPixel((b.width - 1) * (2 * x + 1) / 8, (b.height - 1) * (2 * y + 1) / 8)
        }
        return Integer.toHexString(h)
    }

    private fun currentImageId(): String = if (artRev > 0 && artId.isNotEmpty()) "$artId#$artRev" else artId

    private fun isSaved(): Boolean {
        md?.getRating(MediaMetadataCompat.METADATA_KEY_USER_RATING)?.let { r ->
            if (r.ratingStyle == RatingCompat.RATING_HEART && r.isRated) return r.hasHeart()
        }
        val a = customAction(RE_COLLECTION) ?: return false
        // The action offered is the opposite of the current state: "remove" means it is saved.
        return RE_REMOVE.containsMatchIn(a.action) || RE_REMOVE.containsMatchIn(a.name.toString())
    }

    private fun canSave() = controller?.ratingType == RatingCompat.RATING_HEART || customAction(RE_COLLECTION) != null

    private fun durationMs() = md?.getLong(MediaMetadataCompat.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0L

    private fun extrapolate(s: PlaybackStateCompat): Long {
        var p = s.position
        if (s.state == PlaybackStateCompat.STATE_PLAYING && s.lastPositionUpdateTime > 0) {
            p += ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
        }
        return p
    }

    private fun positionMs(): Long {
        val s = st ?: return 0
        val p = extrapolate(s)
        val d = durationMs()
        return if (d > 0) p.coerceIn(0, d) else p.coerceAtLeast(0)
    }

    private fun shuffleOn() = controller?.shuffleMode?.let {
        it == PlaybackStateCompat.SHUFFLE_MODE_ALL || it == PlaybackStateCompat.SHUFFLE_MODE_GROUP
    } ?: false

    /** Head unit: 0 off, 1 track, 2 context. Same numbers as REPEAT_MODE_NONE/ONE/ALL. */
    private fun repeatMode(): Int = when (controller?.repeatMode) {
        PlaybackStateCompat.REPEAT_MODE_ONE -> 1
        PlaybackStateCompat.REPEAT_MODE_ALL, PlaybackStateCompat.REPEAT_MODE_GROUP -> 2
        else -> 0
    }

    override fun topicValue(topic: String): Map<String, Any?>? = when (topic) {
        "current_track" -> currentTrack()
        "current_context" -> currentContext()
        "playback_speed" -> mapOf("playback_speed" to if (isPlaying()) 1 else 0)
        "shuffle" -> mapOf("shuffle" to shuffleOn())
        "repeat" -> mapOf("repeat" to repeatMode())
        "saved" -> mapOf("can_save" to canSave(), "saved" to isSaved(), "uri" to trackUri())
        "rating" -> mapOf("rating" to 0)
        "status" -> if (controller == null)
            mapOf("code" to 1, "short_text" to context.getString(R.string.hu_spotify_inactive), "long_text" to context.getString(R.string.hu_press_play))
        else mapOf("code" to 0, "short_text" to "", "long_text" to "")
        "track_elapsed" -> {
            val d = durationMs(); val p = positionMs()
            mapOf("duration_ms" to d, "elapsed_time" to p, "percentage" to if (d > 0) (p * 100 / d).toInt() else 0)
        }
        else -> null
    }

    private fun currentTrack(): Map<String, Any?> {
        val m = md
        val uri = trackUri()
        val title = m?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
            ?: m?.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE)
            ?: if (controller == null) context.getString(R.string.hu_spotify_inactive) else ""
        val artist = m?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
            ?: m?.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val album = m?.getString(MediaMetadataCompat.METADATA_KEY_ALBUM) ?: ""
        val episode = uri.startsWith("spotify:episode:")
        return linkedMapOf(
            "album" to mapOf("name" to album, "type" to "album", "uri" to "spotify:album:" + Integer.toHexString(album.hashCode())),
            "artist" to mapOf("name" to artist, "type" to "artist", "uri" to "spotify:artist:" + Integer.toHexString(artist.hashCode())),
            "can_mute" to false,
            "can_pause" to (has(PlaybackStateCompat.ACTION_PAUSE) || has(PlaybackStateCompat.ACTION_PLAY_PAUSE) || controller == null),
            "can_peek_next" to false,
            "can_peek_prev" to false,
            "can_rate" to false,
            "can_resume" to true,
            "can_save" to canSave(),
            "can_seek" to has(PlaybackStateCompat.ACTION_SEEK_TO),
            "can_show_more_albums" to false,
            "can_skip_next" to (has(PlaybackStateCompat.ACTION_SKIP_TO_NEXT) || controller == null),
            "can_skip_prev" to (has(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) || controller == null),
            "can_start_radio" to (customAction(RE_RADIO) != null),
            "duration_ms" to durationMs(),
            "image_id" to currentImageId(),
            "name" to title,
            "rated" to 0,
            "saved" to isSaved(),
            "track_number" to (m?.getLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER) ?: 0L),
            "type" to if (episode) "episode" else "track",
            "uri" to uri,
        )
    }

    private fun currentContext(): Map<String, Any?> {
        val m = md
        val title = m?.getString("com.spotify.music.extra.CONTEXT_TITLE")?.takeIf { it.isNotBlank() }
            ?: contextTitle ?: m?.getString(MediaMetadataCompat.METADATA_KEY_ALBUM) ?: ""
        val uri = m?.getString("com.spotify.music.extra.CONTEXT_URI")?.takeIf { it.isNotBlank() }
            ?: contextUri ?: "spotify:context:current"
        val type = uri.split(':').getOrNull(1)?.takeIf { it in setOf("playlist", "album", "artist", "show") } ?: "playlist"
        return linkedMapOf(
            "can_repeat_context" to true,
            "can_repeat_track" to true,
            "can_shuffle" to true,
            "id" to uri,
            "repeat_context" to (repeatMode() == 2),
            "repeat_track" to (repeatMode() == 1),
            "shuffle" to shuffleOn(),
            "subtitle" to "",
            "title" to title,
            "type" to type,
            "uri" to uri,
        )
    }

    // ---------------------------------------------------------------- calls

    override fun call(procedure: String, args: Map<String, Any?>): Map<String, Any?> {
        when (procedure) {
            "get_image", "get_thumbnail_image" -> {
                val size = ((args["width"] ?: args["height"]) as? Number)?.toInt()
                    ?: if (procedure == "get_thumbnail_image") 50 else imageSize
                val id = (args["id"]?.toString() ?: "").substringBefore('#')
                val (jpeg, real) = images.jpegFinal(id, size)
                if (!real && id.isNotEmpty() && id == artId) retryArt(id)
                return linkedMapOf("height" to size, "image_data" to jpeg, "width" to size)
            }
            "get_recommended_root_items" -> return browseRoot()
            "get_children_of_item" -> return browseChildren(args)
        }
        if (procedure.startsWith("get_")) {
            return topicValue(procedure.removePrefix("get_")) ?: throw UnsupportedCall(procedure)
        }

        log("Command: $procedure $args")
        val tc = controller?.transportControls
        when (procedure) {
            "set_playback_speed" -> {
                val speed = (args["playback_speed"] as? Number)?.toDouble() ?: 1.0
                if (speed > 0) play() else { pendingPlayUntil = 0; tc?.pause() }
            }
            "play", "resume" -> play()
            "pause" -> { pendingPlayUntil = 0; tc?.pause() }
            "skip_next" -> tc?.skipToNext() ?: mediaButton(KeyEvent.KEYCODE_MEDIA_NEXT)
            "skip_previous" -> tc?.skipToPrevious() ?: mediaButton(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "set_playback_position" -> {
                val p = (args["position_ms"] ?: args["position"] ?: args["value"]) as? Number
                if (p != null) tc?.seekTo(p.toLong()) else log("set_playback_position: unknown args $args")
            }
            "seek_to_relative_position" -> {
                val d = (args["value"] ?: args["position_ms"] ?: args["offset"]) as? Number
                if (d != null) tc?.seekTo((positionMs() + d.toLong()).coerceAtLeast(0)) else log("seek_to_relative_position: unknown args $args")
            }
            "set_shuffle" -> tc?.setShuffleMode(if (args["shuffle"] == true) PlaybackStateCompat.SHUFFLE_MODE_ALL else PlaybackStateCompat.SHUFFLE_MODE_NONE)
            "toggle_shuffle" -> tc?.setShuffleMode(if (shuffleOn()) PlaybackStateCompat.SHUFFLE_MODE_NONE else PlaybackStateCompat.SHUFFLE_MODE_ALL)
            "set_repeat" -> tc?.setRepeatMode(
                when ((args["repeat"] as? Number)?.toInt()) {
                    1 -> PlaybackStateCompat.REPEAT_MODE_ONE
                    2 -> PlaybackStateCompat.REPEAT_MODE_ALL
                    else -> PlaybackStateCompat.REPEAT_MODE_NONE
                }
            )
            "toggle_repeat" -> tc?.setRepeatMode((repeatMode() + 1) % 3)
            "set_saved" -> setSaved(args["saved"] == true)
            "start_radio" -> {
                val a = customAction(RE_RADIO)
                if (a != null) tc?.sendCustomAction(a, null) else throw CallFailed("com.spotify.error.unsupported", "No radio action")
            }
            "play_item", "play_uri", "play_spotify_uri", "play_spotify_track_uri" -> playItem((args["id"] ?: args["uri"])?.toString() ?: "")
            "set_rating", "log_message", "set_volume", "increase_volume", "decrease_volume" -> {}
            else -> throw UnsupportedCall(procedure)
        }
        return emptyMap()
    }

    /** Until this time, start playback as soon as Spotify can (it needs ~20–30 s after a cold start). */
    @Volatile private var pendingPlayUntil = 0L

    private fun canPlay() = has(PlaybackStateCompat.ACTION_PLAY) || has(PlaybackStateCompat.ACTION_PLAY_PAUSE)

    private fun play() {
        val tc = controller?.transportControls
        if (tc != null && canPlay()) {
            pendingPlayUntil = 0
            tc.play()
            return
        }
        pendingPlayUntil = SystemClock.elapsedRealtime() + 180_000
        log("Spotify not ready yet → play when it is (max 3 min)")
        if (tc == null) mediaButton(KeyEvent.KEYCODE_MEDIA_PLAY)
        main.post { launcher.launch("play pressed, Spotify not ready") }
    }

    /** Main thread: called whenever Spotify's state changes. */
    private fun maybeDeferredPlay() {
        if (controller != null && canPlay()) launcher.spotifyReady()
        if (pendingPlayUntil == 0L) return
        if (SystemClock.elapsedRealtime() > pendingPlayUntil) { pendingPlayUntil = 0; return }
        val tc = controller?.transportControls ?: return
        if (canPlay() && !isPlaying()) {
            log("Spotify ready → starting deferred playback")
            pendingPlayUntil = 0
            tc.play()
            Thread({ remote.ensure() }, "app-remote-connect").start()
        }
    }

    /** Main thread, before the controller is dropped: bring Spotify back if we are in the car. */
    private fun spotifyDied() {
        if (!headUnitConnected) return
        val wasPlaying = isPlaying()
        main.postDelayed({
            if (!headUnitConnected || (controller != null && canPlay())) return@postDelayed
            if (wasPlaying) pendingPlayUntil = SystemClock.elapsedRealtime() + 180_000
            launcher.launch("Spotify was closed" + if (wasPlaying) ", resuming" else "")
        }, 3000)
    }

    /** Wakes up Spotify even when it has no session yet (explicit broadcast to its receiver). */
    private fun mediaButton(keyCode: Int) {
        log("Spotify not attached → sending media button $keyCode to Spotify")
        val comp = ComponentName(SPOTIFY, SPOTIFY_MEDIA_BUTTON_RECEIVER)
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            // FLAG_INCLUDE_STOPPED_PACKAGES: also reaches Spotify after "force stop".
            context.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(comp)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, keyCode)))
        }
    }

    private fun setSaved(saved: Boolean) {
        if (remote.setSaved(trackUri(), saved)) {
            log("Saved state set via App Remote: $saved")
            return
        }
        val c = controller ?: return
        if (isSaved() == saved) return
        c.transportControls.setRating(RatingCompat.newHeartRating(saved))
        // Fallback: if the rating did not stick, use Spotify's own "add/remove collection" action.
        main.postDelayed({
            if (isSaved() != saved) {
                val a = customAction(RE_COLLECTION)
                if (a != null) {
                    log("setRating had no effect, using custom action ${a.action}")
                    c.transportControls.sendCustomAction(a, null)
                }
            }
        }, 1500)
    }

    private fun playItem(id: String) {
        if (id.isEmpty()) throw CallFailed("wamp.error.invalid_argument", "no id")
        val title = remote.titleFor(id) ?: browser.titleFor(id)
        if (remote.play(id)) {
            log("Playing $id via App Remote")
        } else if (id.startsWith("spotify:") && controller != null) {
            controller!!.transportControls.playFromUri(Uri.parse(id), null)
        } else if (!browser.play(id)) {
            throw CallFailed("com.spotify.error.unsupported", "Cannot play $id")
        }
        contextUri = id
        contextTitle = title
        notifyChanged("current_context")
    }

    // ---------------------------------------------------------------- browsing

    private fun itemMap(i: MediaBrowserCompat.MediaItem): Map<String, Any?> {
        val d = i.description
        val id = i.mediaId ?: ""
        val image = d.iconUri?.toString() ?: d.iconBitmap?.let { bmp ->
            ("browse:" + id).also { images.putBitmap(it, bmp) }
        } ?: ""
        return linkedMapOf(
            "available_offline" to false,
            "has_children" to i.isBrowsable,
            "id" to id,
            "image_id" to image,
            "metadata" to emptyMap<String, Any>(),
            "playable" to i.isPlayable,
            "subtitle" to (d.subtitle?.toString() ?: ""),
            "title" to (d.title?.toString() ?: ""),
            "uri" to id,
        )
    }

    private fun listResult(items: List<Map<String, Any?>>, offset: Int, limit: Int) = linkedMapOf(
        "items" to items.drop(offset).take(limit),
        "limit" to limit,
        "offset" to offset,
        "total" to items.size,
    )

    private fun unavailable() = listResult(
        listOf(
            linkedMapOf(
                "available_offline" to false, "has_children" to false, "id" to "hubridge:unavailable",
                "image_id" to "", "metadata" to emptyMap<String, Any>(), "playable" to false,
                "subtitle" to context.getString(R.string.hu_library_hint), "title" to context.getString(R.string.hu_library_unavailable),
                "uri" to "hubridge:unavailable",
            )
        ), 0, 50
    )

    private fun remoteItemMap(i: com.spotify.protocol.types.ListItem): Map<String, Any?> = linkedMapOf(
        "available_offline" to false,
        "has_children" to i.hasChildren,
        "id" to i.id,
        "image_id" to (i.imageUri?.raw ?: ""),
        "metadata" to emptyMap<String, Any>(),
        "playable" to i.playable,
        "subtitle" to (i.subtitle ?: ""),
        "title" to (i.title ?: ""),
        "uri" to (i.uri ?: i.id),
    )

    /**
     * The head unit expects exactly the four root entries Spotify 8.6.98 sent (see capture);
     * with App Remote's home sections it re-requested the root in a loop and hung.
     */
    private fun fixedRoot(): Map<String, Any?> {
        fun root(id: String, title: String, icon: String, offline: Boolean) = linkedMapOf(
            "available_offline" to offline,
            "has_children" to true,
            "id" to id,
            "image_id" to "android.resource://com.spotify.music/drawable/$icon",
            "metadata" to emptyMap<String, Any>(),
            "playable" to false,
            "subtitle" to "",
            "title" to title,
            "uri" to id,
        )
        return listResult(
            listOf(
                root("com.spotify.inter-app.home", context.getString(R.string.hu_home), "ic_eis_home", false),
                root("com.spotify.recently-played", context.getString(R.string.hu_recent), "ic_eis_recently_played", false),
                root("com.spotify.your-library", context.getString(R.string.hu_library), "ic_eis_your_library", true),
                root("com.spotify.browse", context.getString(R.string.hu_browse), "ic_eis_browse", false),
            ), 0, 4
        )
    }

    private fun browseRoot(): Map<String, Any?> {
        if (remote.ensure() != null) return fixedRoot()
        val root = browser.root() ?: return unavailable()
        val items = browser.children(root) ?: return unavailable()
        return listResult(items.map(::itemMap), 0, 50)
    }

    private fun browseChildren(args: Map<String, Any?>): Map<String, Any?> {
        val parent = args["parent_id"]?.toString() ?: return unavailable()
        val offset = (args["offset"] as? Number)?.toInt() ?: 0
        val limit = (args["limit"] as? Number)?.toInt() ?: 30
        remote.children(parent, limit, offset)?.let { r ->
            val items = r.items.orEmpty()
            // Spotify sometimes reports a larger total than it delivers (filtered items). The head
            // unit then re-requests the missing offset forever, so trust the items, not the total.
            val total = if (items.size < limit) offset + items.size else maxOf(r.total, offset + items.size)
            if (total != r.total) log("Browse: $parent total ${r.total} → $total (offset $offset, ${items.size} items)")
            return linkedMapOf(
                "items" to items.map(::remoteItemMap),
                "limit" to limit,
                "offset" to offset,
                "total" to total,
            )
        }
        if (parent == "com.spotify.inter-app.home") {
            // App Remote may not know the old head-unit id: show Spotify's home sections instead.
            remote.recommended()?.let { r -> return listResult(r.items.orEmpty().map(::remoteItemMap), offset, limit) }
        }
        val items = browser.children(parent) ?: return unavailable()
        return listResult(items.map(::itemMap), offset, limit)
    }

    // ---------------------------------------------------------------- diagnostics

    /** Logs what Spotify exposes, so we can adjust mappings from a car test log. */
    private fun dumpDiagnostics(c: MediaControllerCompat, force: Boolean) {
        val s = c.playbackState
        val actions = s?.customActions?.joinToString { "${it.action}='${it.name}'" } ?: ""
        val key = "${s?.actions}|$actions"
        if (!force && key == lastActionsDump) return
        lastActionsDump = key
        log("Spotify actions=${s?.actions} ratingType=${c.ratingType} shuffle=${c.shuffleMode} repeat=${c.repeatMode}")
        log("Spotify custom actions: $actions")
        if (force) {
            c.metadata?.let { m ->
                val keys = m.keySet().joinToString { k ->
                    val v = m.bundle.get(k)
                    "$k=" + when (v) {
                        is Bitmap -> "<bitmap ${v.width}x${v.height}>"
                        null -> "null"
                        else -> v.toString().take(80)
                    }
                }
                log("Spotify metadata: $keys")
            }
            log("Spotify queueTitle=${c.queueTitle} extras=${c.extras?.keySet()}")
        }
    }
}
