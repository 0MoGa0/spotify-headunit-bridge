package de.dermogga.hubridge.backend

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import androidx.media.MediaBrowserServiceCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Browsing via Spotify's MediaBrowserService. Spotify may only serve allow-listed clients;
 * if it refuses us, [available] stays false and the head unit gets an explanatory item.
 *
 * All public methods block (with timeouts) and must NOT be called on the main thread.
 */
class SpotifyBrowser(private val context: Context, private val log: (String) -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var browser: MediaBrowserCompat? = null
    @Volatile var available = false
        private set
    @Volatile private var failedAt = 0L

    private class Cached(val at: Long, val items: List<MediaBrowserCompat.MediaItem>)
    private val cache = HashMap<String, Cached>()
    private val titles = HashMap<String, String>()

    private fun component(): ComponentName? {
        val intent = Intent(MediaBrowserServiceCompat.SERVICE_INTERFACE).setPackage(SpotifyBackend.SPOTIFY)
        val ri = context.packageManager.queryIntentServices(intent, 0).firstOrNull() ?: return null
        return ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name)
    }

    /** Connect if needed. Returns true when connected. */
    private fun ensureConnected(): Boolean {
        browser?.let { if (it.isConnected) return true }
        if (System.currentTimeMillis() - failedAt < 30_000) return false
        val comp = component()
        if (comp == null) {
            log("Browse: Spotify has no MediaBrowserService (or is not installed)")
            failedAt = System.currentTimeMillis()
            return false
        }
        val latch = CountDownLatch(1)
        var ok = false
        main.post {
            val cb = object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() { ok = true; latch.countDown() }
                override fun onConnectionFailed() { latch.countDown() }
                override fun onConnectionSuspended() { available = false }
            }
            browser?.disconnect()
            browser = MediaBrowserCompat(context, comp, cb, null).also { it.connect() }
        }
        latch.await(6, TimeUnit.SECONDS)
        available = ok
        if (ok) log("Browse: connected to ${comp.className}, root=${browser?.root}")
        else { log("Browse: Spotify refused or timed out (${comp.className})"); failedAt = System.currentTimeMillis() }
        return ok
    }

    fun root(): String? = if (ensureConnected()) browser?.root else null

    fun children(parentId: String): List<MediaBrowserCompat.MediaItem>? {
        synchronized(cache) {
            cache[parentId]?.let { if (System.currentTimeMillis() - it.at < 60_000) return it.items }
        }
        if (!ensureConnected()) return null
        val latch = CountDownLatch(1)
        var result: List<MediaBrowserCompat.MediaItem>? = null
        val sub = object : MediaBrowserCompat.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowserCompat.MediaItem>) {
                result = children.toList(); latch.countDown()
            }
            override fun onError(parentId: String) { latch.countDown() }
        }
        main.post { browser?.subscribe(parentId, sub) }
        latch.await(8, TimeUnit.SECONDS)
        main.post { try { browser?.unsubscribe(parentId, sub) } catch (_: Exception) {} }
        val r = result
        if (r == null) log("Browse: no children for $parentId (timeout/error)")
        else {
            log("Browse: $parentId -> ${r.size} items")
            synchronized(cache) { cache[parentId] = Cached(System.currentTimeMillis(), r) }
            synchronized(titles) { r.forEach { i -> i.mediaId?.let { titles[it] = i.description.title?.toString() ?: "" } } }
        }
        return r
    }

    fun titleFor(mediaId: String): String? = synchronized(titles) { titles[mediaId] }

    /** Play a browse item through the browser's own session. */
    fun play(mediaId: String): Boolean {
        val b = browser ?: return false
        if (!b.isConnected) return false
        return try {
            MediaControllerCompat(context, b.sessionToken).transportControls.playFromMediaId(mediaId, null)
            true
        } catch (e: Exception) {
            log("Browse: playFromMediaId failed: ${e.message}")
            false
        }
    }

    fun close() {
        main.post { browser?.disconnect(); browser = null }
    }
}
