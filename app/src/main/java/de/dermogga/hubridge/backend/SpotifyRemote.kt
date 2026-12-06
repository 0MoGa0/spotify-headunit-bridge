package de.dermogga.hubridge.backend

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.ContentApi
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import com.spotify.protocol.types.ListItem
import com.spotify.protocol.types.ListItems
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Spotify's official App Remote SDK. It talks the same "interapp" protocol as the head unit,
 * so browsing, images and library state map 1:1. Needs a one-time authorization from the UI
 * ([authorize]); the service then connects silently.
 *
 * Blocking methods must not be called on the main thread.
 */
class SpotifyRemote(context: Context, private val log: (String) -> Unit) {

    companion object {
        /** Built-in Spotify developer app (development mode: only allow-listed accounts). */
        const val DEFAULT_CLIENT_ID = "0056b04a337e4edea62af23e0f50922a"
        const val REDIRECT_URI = "hubridge://callback"
        private const val PREF_CLIENT_ID = "spotify_client_id"

        /** The user's own Spotify developer app, or the built-in one. */
        fun clientId(c: Context): String = customClientId(c) ?: DEFAULT_CLIENT_ID

        fun customClientId(c: Context): String? = prefs(c).getString(PREF_CLIENT_ID, null)?.takeIf { it.isNotBlank() }

        /** Valid ids are 32 hex characters. Returns false if [id] is malformed. */
        fun setCustomClientId(c: Context, id: String?): Boolean {
            val clean = id?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (clean != null && !Regex("[0-9a-f]{32}").matches(clean)) return false
            if (clean != customClientId(c)) {
                prefs(c).edit().putString(PREF_CLIENT_ID, clean).putBoolean("spotify_authorized", false).apply()
            }
            return true
        }

        private fun params(c: Context, showAuth: Boolean) = ConnectionParams.Builder(clientId(c))
            .setRedirectUri(REDIRECT_URI)
            .showAuthView(showAuth)
            .build()

        private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

        /** Whether the user completed the Spotify authorization (cleared if Spotify rejects us). */
        fun isAuthorized(c: Context) = prefs(c).getBoolean("spotify_authorized", false)

        /** Interactive first-time authorization; call from an Activity. */
        fun authorize(activity: Context, done: (Boolean, String) -> Unit) {
            SpotifyAppRemote.connect(activity, params(activity, true), object : Connector.ConnectionListener {
                override fun onConnected(remote: SpotifyAppRemote) {
                    SpotifyAppRemote.disconnect(remote)
                    prefs(activity).edit().putBoolean("spotify_authorized", true).apply()
                    done(true, "Spotify connection allowed")
                }
                override fun onFailure(t: Throwable) = done(false, "${t.javaClass.simpleName}: ${t.message}")
            })
        }
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var remote: SpotifyAppRemote? = null
    @Volatile private var lastAttempt = 0L
    @Volatile var lastError: String? = null
        private set

    /** Items we have handed out, so play/children calls get the full ListItem back. */
    private val known = HashMap<String, ListItem>()

    val connected get() = remote?.isConnected == true

    /** Connect silently if needed (waits up to 6 s). */
    fun ensure(): SpotifyAppRemote? {
        remote?.let { if (it.isConnected) return it }
        val now = System.currentTimeMillis()
        if (now - lastAttempt < 15_000) return null
        lastAttempt = now
        val latch = CountDownLatch(1)
        main.post {
            SpotifyAppRemote.connect(appContext, params(appContext, false), object : Connector.ConnectionListener {
                override fun onConnected(r: SpotifyAppRemote) {
                    remote = r
                    lastError = null
                    log("App Remote: connected")
                    latch.countDown()
                }
                override fun onFailure(t: Throwable) {
                    lastError = "${t.javaClass.simpleName}: ${t.message}"
                    log("App Remote: connection failed: $lastError")
                    if (t.javaClass.simpleName == "UserNotAuthorizedException")
                        prefs(appContext).edit().putBoolean("spotify_authorized", false).apply()
                    latch.countDown()
                }
            })
        }
        latch.await(6, TimeUnit.SECONDS)
        return remote?.takeIf { it.isConnected }
    }

    fun close() {
        main.post { remote?.let { SpotifyAppRemote.disconnect(it) }; remote = null }
    }

    private fun <T> CallResult<T>.get(what: String, timeoutS: Long = 8): T? {
        val r = await(timeoutS, TimeUnit.SECONDS)
        if (r.isSuccessful) return r.data
        log("App Remote: $what failed: ${r.error?.javaClass?.simpleName} ${r.error?.message}")
        return null
    }

    private fun remember(items: ListItems?): ListItems? {
        items?.items?.let { synchronized(known) { it.forEach { i -> known[i.id] = i } } }
        return items
    }

    fun recommended(): ListItems? {
        val r = ensure() ?: return null
        return remember(r.contentApi.getRecommendedContentItems(ContentApi.ContentType.AUTOMOTIVE).get("root items"))
    }

    fun children(id: String, limit: Int, offset: Int): ListItems? {
        val r = ensure() ?: return null
        val item = synchronized(known) { known[id] } ?: ListItem(id, id, null, "", "", false, true)
        return remember(r.contentApi.getChildrenOfItem(item, limit, offset).get("children of $id"))
    }

    fun titleFor(id: String): String? = synchronized(known) { known[id]?.title }

    fun play(id: String): Boolean {
        val r = ensure() ?: return false
        val item = synchronized(known) { known[id] } ?: ListItem(id, id, null, "", "", true, false)
        r.contentApi.playContentItem(item).get("play $id") ?: return false
        return true
    }

    fun image(rawId: String, sizePx: Int): Bitmap? {
        val r = ensure() ?: return null
        val dim = when {
            sizePx <= 144 -> Image.Dimension.THUMBNAIL
            sizePx <= 240 -> Image.Dimension.X_SMALL
            sizePx <= 360 -> Image.Dimension.SMALL
            else -> Image.Dimension.MEDIUM
        }
        return r.imagesApi.getImage(ImageUri(rawId), dim).get("image $rawId")
    }

    /** null = unknown (not connected). */
    fun isSaved(uri: String): Boolean? {
        val r = remote?.takeIf { it.isConnected } ?: return null
        return r.userApi.getLibraryState(uri).get("library state", 3)?.isAdded
    }

    fun setSaved(uri: String, saved: Boolean): Boolean {
        val r = ensure() ?: return false
        val res = if (saved) r.userApi.addToLibrary(uri) else r.userApi.removeFromLibrary(uri)
        return res.get(if (saved) "add to library" else "remove from library") != null
    }
}
