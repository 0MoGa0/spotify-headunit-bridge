package de.dermogga.hubridge.backend

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager

/**
 * Brings Spotify's UI up from the background. After a cold start (reboot, force stop) Spotify's
 * background process only offers "play from URI/search" and its App Remote service doesn't answer;
 * it becomes fully ready only once its activity has been opened.
 *
 * Android blocks activity starts from the background. The user-granted "display over other apps"
 * permission is the exemption; on newer Android versions it additionally needs a visible overlay
 * window, so we show an invisible 1×1 px one while launching.
 */
class SpotifyLauncher(private val context: Context, private val log: (String) -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastLaunch = 0L

    fun allowed() = Settings.canDrawOverlays(context)

    fun launch(reason: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunch < 20_000) return
        lastLaunch = now
        val intent = context.packageManager.getLaunchIntentForPackage(SPOTIFY)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (intent == null) { log("Spotify is not installed"); return }
        if (!allowed()) {
            log("Cannot open Spotify ($reason): permission \"Über anderen Apps einblenden\" missing")
            return
        }
        main.post {
            val wm = context.getSystemService(WindowManager::class.java)
            val dot = View(context)
            val added = try {
                wm.addView(dot, WindowManager.LayoutParams(
                    1, 1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT,
                ))
                true
            } catch (e: Exception) {
                log("Overlay failed: ${e.javaClass.simpleName} ${e.message}"); false
            }
            main.postDelayed({
                try {
                    context.startActivity(intent)
                    log("Opening Spotify ($reason)")
                } catch (e: Exception) {
                    log("Opening Spotify failed: ${e.javaClass.simpleName} ${e.message}")
                }
                if (added) main.postDelayed({ try { wm.removeView(dot) } catch (_: Exception) {} }, 3000)
            }, 300)
        }
    }

    companion object { const val SPOTIFY = "com.spotify.music" }
}
