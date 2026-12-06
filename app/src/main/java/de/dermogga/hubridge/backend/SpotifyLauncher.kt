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

    /** When we last opened Spotify ourselves (0 = not pending a return to the background). */
    @Volatile private var openedAt = 0L

    fun launch(reason: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunch < 20_000) return
        lastLaunch = now
        val intent = context.packageManager.getLaunchIntentForPackage(SPOTIFY)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (intent == null) { log("Spotify is not installed"); return }
        if (!allowed()) {
            log("Cannot open Spotify ($reason): permission \"display over other apps\" missing")
            return
        }
        openedAt = now
        startFromBackground(intent, "Opening Spotify ($reason)")
    }

    /**
     * Spotify is ready (can play). If we opened it and the user wants that, go back to the home
     * screen a moment later, so Spotify doesn't stay on the car's screen. Spotify keeps playing.
     */
    fun spotifyReady() {
        val opened = openedAt
        if (opened == 0L) return
        openedAt = 0
        if (SystemClock.elapsedRealtime() - opened > 120_000) return
        if (!context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(PREF_TO_BACKGROUND, true)) return
        main.postDelayed({
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startFromBackground(home, "Spotify ready → back to home screen")
        }, 2500)
    }

    /** Activity start from the background: needs the overlay permission plus a visible overlay window. */
    private fun startFromBackground(intent: Intent, what: String) {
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
                    log(what)
                } catch (e: Exception) {
                    log("$what failed: ${e.javaClass.simpleName} ${e.message}")
                }
                if (added) main.postDelayed({ try { wm.removeView(dot) } catch (_: Exception) {} }, 3000)
            }, 300)
        }
    }

    companion object {
        const val SPOTIFY = "com.spotify.music"
        const val PREF_TO_BACKGROUND = "spotify_to_background"
    }
}
