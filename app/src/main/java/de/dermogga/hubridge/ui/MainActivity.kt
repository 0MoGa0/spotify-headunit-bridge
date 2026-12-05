package de.dermogga.hubridge.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.net.Uri
import android.os.PowerManager
import android.widget.CheckBox
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import de.dermogga.hubridge.backend.SpotifyRemote
import de.dermogga.hubridge.service.AppLog
import de.dermogga.hubridge.service.BridgeService

/** Minimal debug UI: permissions, start/stop, live log. */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(this)

        val pad = (16 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 16f }
        val start = Button(this).apply { text = "Bridge starten"; setOnClickListener { startBridge() } }
        val stop = Button(this).apply {
            text = "Stoppen"
            setOnClickListener { BridgeService.stop(this@MainActivity); updateStatus() }
        }
        val access = Button(this).apply {
            text = "Benachrichtigungszugriff"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        val authorize = Button(this).apply {
            text = "Mit Spotify verbinden"
            setOnClickListener {
                AppLog.log("Requesting Spotify authorization …")
                val req = AuthorizationRequest.Builder(
                    SpotifyRemote.CLIENT_ID, AuthorizationResponse.Type.TOKEN, SpotifyRemote.REDIRECT_URI
                ).setScopes(arrayOf("app-remote-control")).build()
                AuthorizationClient.openLoginActivity(this@MainActivity, REQ_AUTH, req)
            }
        }
        val battery = Button(this).apply {
            text = "Akku-Optimierung aus"
            setOnClickListener {
                @Suppress("BatteryLife") // needed: the bridge must survive in the background all day
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        }
        val overlay = Button(this).apply {
            text = "Spotify öffnen erlauben"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val fake = CheckBox(this).apply {
            text = "Testdaten statt Spotify (nach Stop/Start aktiv)"
            isChecked = prefs.getBoolean("use_fake", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("use_fake", on).apply() }
        }
        logView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; setTextIsSelectable(true) }
        scroll = ScrollView(this).apply { addView(logView) }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(start); addView(stop)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(access); addView(authorize)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(battery); addView(overlay)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(fake, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        logView.text = AppLog.snapshot().joinToString("\n")
        scrollToEnd()
        AppLog.listener = { line ->
            runOnUiThread {
                logView.append("\n" + line)
                scrollToEnd()
                updateStatus()
            }
        }
        updateStatus()
    }

    override fun onPause() {
        AppLog.listener = null
        super.onPause()
    }

    private fun scrollToEnd() = scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }

    private fun updateStatus() {
        status.text = (if (BridgeService.running) "Läuft" else "Gestoppt") +
            (if (BridgeService.isEnabled(this)) " (Autostart an)" else "") +
            "\nBenachrichtigungszugriff: " + (if (hasNotificationAccess()) "ja" else "NEIN – für Spotify nötig") +
            "\nÜber anderen Apps einblenden: " + (if (Settings.canDrawOverlays(this)) "ja" else "NEIN – Spotify kann nicht automatisch starten") +
            "\nAkku-Optimierung: " + (if (ignoresBatteryOptimizations()) "aus (gut)" else "AN – Android kann die Bridge beenden") +
            (AppLog.file?.let { "\nLog: ${it.absolutePath}" } ?: "")
    }

    private fun ignoresBatteryOptimizations(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun hasNotificationAccess(): Boolean =
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true

    private fun neededPermissions(): List<String> {
        val p = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) p += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        return p.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun startBridge() {
        val missing = neededPermissions()
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 1)
            return
        }
        BridgeService.start(this)
        updateStatus()
    }

    @Deprecated("Activity result API of the Spotify auth SDK")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_AUTH) return
        val resp = AuthorizationClient.getResponse(resultCode, data)
        when (resp.type) {
            AuthorizationResponse.Type.TOKEN -> {
                AppLog.log("Spotify authorization OK, testing App Remote …")
                SpotifyRemote.authorize(this) { ok, msg -> AppLog.log((if (ok) "OK: " else "App Remote Fehler: ") + msg) }
            }
            AuthorizationResponse.Type.ERROR -> AppLog.log("Spotify authorization error: ${resp.error}")
            else -> AppLog.log("Spotify authorization: ${resp.type}")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            AppLog.log("Bluetooth permission denied; cannot start")
            return
        }
        BridgeService.start(this)
        updateStatus()
    }

    private companion object {
        const val REQ_AUTH = 1337
    }
}
