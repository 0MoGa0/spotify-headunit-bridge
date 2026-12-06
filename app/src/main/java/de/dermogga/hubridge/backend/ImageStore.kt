package de.dermogga.hubridge.backend

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cover art for get_image. Ids are either our own "spotify:image:…" ids for bitmaps we got from
 * Spotify's MediaSession, or loadable URIs (https, content, android.resource) from browse items.
 * Results are cached as JPEG because the head unit asks for the same image several times.
 */
class ImageStore(private val context: Context, private val log: (String) -> Unit) {

    /** Optional loader for "spotify:image:…" ids (App Remote). */
    @Volatile var spotifyLoader: ((String, Int) -> Bitmap?)? = null

    private val bitmaps = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 8
    }
    private val jpegs = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 60
    }

    /**
     * Bitmap to use when [id] can't be loaded (e.g. App Remote not connected). The latest one
     * wins: Spotify first sends a placeholder and the real cover a moment later.
     */
    @Synchronized
    fun putBitmap(id: String, bmp: Bitmap) {
        bitmaps[id] = bmp
    }

    /**
     * JPEG of the image, square [size] px. Order: cache → loader (App Remote / URL) →
     * bitmap from the MediaSession → placeholder. Only loader results are cached, so a
     * fallback can still be replaced by the real image on the next request.
     */
    fun jpeg(id: String, size: Int): ByteArray = jpegFinal(id, size).first

    /** Like [jpeg]; second = true if it is the real image (not a fallback/placeholder). */
    fun jpegFinal(id: String, size: Int): Pair<ByteArray, Boolean> {
        val key = "$id@$size"
        synchronized(this) { jpegs[key]?.let { return it to true } }
        load(id, size)?.let { src ->
            val out = encode(src, size)
            synchronized(this) { jpegs[key] = out }
            return out to true
        }
        val fallback = synchronized(this) { bitmaps[id] }
        return encode(fallback ?: placeholder(size), size) to false
    }

    private fun load(id: String, size: Int): Bitmap? {
        if (id.isEmpty()) return null
        return try {
            val uri = Uri.parse(id)
            when (uri.scheme) {
                "spotify" -> spotifyLoader?.invoke(id, size)
                "http", "https" -> {
                    val c = URL(id).openConnection() as HttpURLConnection
                    c.connectTimeout = 4000; c.readTimeout = 4000
                    c.inputStream.use { BitmapFactory.decodeStream(it) }
                }
                "content", "android.resource", "file" ->
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                else -> null
            }
        } catch (e: Exception) {
            log("Image load failed for $id: ${e.javaClass.simpleName} ${e.message}")
            null
        }
    }

    private fun encode(src: Bitmap, size: Int): ByteArray {
        // Center-crop to a square, scale to size x size, white background (JPEG has no alpha).
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        val s = minOf(src.width, src.height)
        val srcRect = Rect((src.width - s) / 2, (src.height - s) / 2, (src.width + s) / 2, (src.height + s) / 2)
        c.drawBitmap(src, srcRect, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        out.recycle()
        return bos.toByteArray()
    }

    private fun placeholder(size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(40, 40, 40))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 215, 96); textAlign = Paint.Align.CENTER; textSize = size / 2.5f }
        c.drawText("♪", size / 2f, size * 0.65f, p)
        return b
    }
}
