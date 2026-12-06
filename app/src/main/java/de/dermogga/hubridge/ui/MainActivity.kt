package de.dermogga.hubridge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import de.dermogga.hubridge.R
import de.dermogga.hubridge.backend.NowPlaying
import de.dermogga.hubridge.backend.SpotifyLauncher
import de.dermogga.hubridge.backend.SpotifyRemote
import de.dermogga.hubridge.service.Lang
import de.dermogga.hubridge.service.AppLog
import de.dermogga.hubridge.service.BridgeService
import kotlinx.coroutines.delay

/** Snapshot of everything the UI shows; refreshed every second (settings change outside the app). */
data class AppState(
    val running: Boolean = false,
    val enabled: Boolean = false,
    val headUnit: String? = null,
    val runtimePermissions: Boolean = false,
    val notificationAccess: Boolean = false,
    val spotifyInstalled: Boolean = false,
    val spotifyAuthorized: Boolean = false,
    val overlay: Boolean = false,
    val battery: Boolean = false,
    val fakeData: Boolean = false,
    val setupDone: Boolean = false,
    val version: String = "",
    val logPath: String? = null,
    val nowPlaying: NowPlaying? = null,
    val language: String = Lang.EN,
    val spotifyToBackground: Boolean = true,
    val customClientId: String? = null,
    val packageName: String = "",
    val sha1: String = "",
    val logToFile: Boolean = false,
    val deviceInfo: String = "",
)

/** Everything the UI can ask the activity to do. */
interface Actions {
    fun requestRuntimePermissions()
    fun openNotificationAccess()
    fun authorizeSpotify()
    fun openOverlaySettings()
    fun requestBatteryExemption()
    fun setBridgeEnabled(on: Boolean)
    fun setFakeData(on: Boolean)
    fun finishSetup()
    fun restartSetup()
    fun setLanguage(tag: String)
    fun setSpotifyToBackground(on: Boolean)
    fun openSpotifyApp()
    fun closeSpotifyApp()
    fun openDashboard()
    fun shareSpotifyValues()
    fun copy(label: String, value: String)
    /** false if the id is malformed; null resets to the built-in app. */
    fun setCustomClientId(id: String?): Boolean
    fun setLogToFile(on: Boolean)
    fun deleteLogs()
    fun shareLog()
    fun openWebsite()
}

class MainActivity : ComponentActivity(), Actions {

    private var state by mutableStateOf(AppState())
    private val log = mutableStateListOf<String>()
    private var authMessage by mutableStateOf<String?>(null)
    private var showSpotifyApp by mutableStateOf(false)
    private val sha1 by lazy { signingSha1() }
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private val authLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val resp = AuthorizationClient.getResponse(r.resultCode, r.data)
            when (resp.type) {
                AuthorizationResponse.Type.TOKEN -> {
                    AppLog.log("Spotify authorization OK, testing App Remote …")
                    authMessage = getString(R.string.auth_checking)
                    SpotifyRemote.authorize(this) { ok, msg ->
                        AppLog.log((if (ok) "OK: " else "App Remote Fehler: ") + msg)
                        runOnUiThread {
                            authMessage = when {
                                ok -> getString(R.string.own_authorized)
                                SpotifyRemote.customClientId(this) == null -> msg + "\n\n" + getString(R.string.auth_failed_hint)
                                else -> msg
                            }
                            refresh()
                        }
                    }
                }
                AuthorizationResponse.Type.ERROR -> {
                    AppLog.log("Spotify authorization error: ${resp.error}")
                    authMessage = getString(R.string.auth_error, resp.error) +
                        (if (SpotifyRemote.customClientId(this) == null) "\n\n" + getString(R.string.auth_failed_hint) else "")
                }
                else -> authMessage = null
            }
        }

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Lang.init(this)
        AppLog.init(this)
        refresh()
        setContent {
            LaunchedEffect(Unit) {
                while (true) { delay(1000); refresh() }
            }
            HubTheme {
                when {
                    showSpotifyApp -> SpotifyAppScreen(state, authMessage, this)
                    state.setupDone -> HomeScreen(state, log, this)
                    else -> SetupWizard(state, authMessage, this)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        log.clear(); log.addAll(AppLog.snapshot().takeLast(LOG_LINES))
        AppLog.listener = { line ->
            runOnUiThread {
                log.add(line)
                if (log.size > LOG_LINES) log.removeRange(0, log.size - LOG_LINES)
            }
        }
        refresh()
    }

    override fun onPause() {
        AppLog.listener = null
        super.onPause()
    }

    private fun refresh() {
        state = AppState(
            running = BridgeService.running,
            enabled = BridgeService.isEnabled(this),
            headUnit = BridgeService.headUnit,
            runtimePermissions = missingPermissions().isEmpty(),
            notificationAccess = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
                ?.contains(packageName) == true,
            spotifyInstalled = packageManager.getLaunchIntentForPackage(SPOTIFY) != null,
            spotifyAuthorized = SpotifyRemote.isAuthorized(this),
            overlay = Settings.canDrawOverlays(this),
            battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
            fakeData = prefs.getBoolean("use_fake", false),
            setupDone = prefs.getBoolean("setup_done", false),
            version = packageManager.getPackageInfo(packageName, 0).versionName ?: "",
            logPath = AppLog.file?.absolutePath,
            nowPlaying = if (BridgeService.running) NowPlaying.current else null,
            language = Lang.current(this),
            spotifyToBackground = prefs.getBoolean(SpotifyLauncher.PREF_TO_BACKGROUND, true),
            customClientId = SpotifyRemote.customClientId(this),
            packageName = packageName,
            sha1 = sha1,
            logToFile = AppLog.fileLoggingEnabled(this),
            deviceInfo = AppLog.deviceInfo(),
        )
    }

    private fun missingPermissions(): List<String> {
        val p = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) p += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        return p.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    // ------------------------------------------------------------------ Actions

    override fun requestRuntimePermissions() {
        val missing = missingPermissions()
        if (missing.isEmpty()) return
        // After two denials Android stops showing the dialog: send the user to the app settings.
        if (missing.any { prefs.getInt("denied_$it", 0) >= 2 }) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            return
        }
        missing.forEach { prefs.edit().putInt("denied_$it", prefs.getInt("denied_$it", 0) + 1).apply() }
        permissionLauncher.launch(missing.toTypedArray())
    }

    override fun openNotificationAccess() =
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    override fun authorizeSpotify() {
        AppLog.log("Requesting Spotify authorization …")
        authMessage = null
        val req = AuthorizationRequest.Builder(
            SpotifyRemote.clientId(this), AuthorizationResponse.Type.TOKEN, SpotifyRemote.REDIRECT_URI
        ).setScopes(arrayOf("app-remote-control")).build()
        authLauncher.launch(AuthorizationClient.createLoginActivityIntent(this, req))
    }

    override fun openOverlaySettings() =
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))

    override fun requestBatteryExemption() {
        @Suppress("BatteryLife") // the bridge has to run in the background all day
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    override fun setBridgeEnabled(on: Boolean) {
        if (on) {
            if (missingPermissions().isNotEmpty()) { requestRuntimePermissions(); return }
            BridgeService.start(this)
        } else {
            BridgeService.stop(this)
        }
        refresh()
    }

    override fun setFakeData(on: Boolean) {
        prefs.edit().putBoolean("use_fake", on).apply()
        if (BridgeService.running) { BridgeService.stop(this); BridgeService.start(this) }
        refresh()
    }

    override fun finishSetup() {
        prefs.edit().putBoolean("setup_done", true).apply()
        setBridgeEnabled(true)
    }

    override fun restartSetup() {
        prefs.edit().putBoolean("setup_done", false).apply()
        refresh()
    }

    override fun setLanguage(tag: String) {
        Lang.set(this, tag)
        // Android 13+ applies it app-wide (activity and service) by itself.
        if (Build.VERSION.SDK_INT < 33) {
            recreate()
            if (BridgeService.running) { BridgeService.stop(this); BridgeService.start(this) }
        }
    }

    override fun setSpotifyToBackground(on: Boolean) {
        prefs.edit().putBoolean(SpotifyLauncher.PREF_TO_BACKGROUND, on).apply()
        refresh()
    }

    override fun openSpotifyApp() { authMessage = null; showSpotifyApp = true }
    override fun closeSpotifyApp() { showSpotifyApp = false }

    override fun openDashboard() =
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard")))

    override fun shareSpotifyValues() {
        val text = getString(R.string.own_share_text, SpotifyRemote.REDIRECT_URI, packageName, sha1)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.own_app_title))
                .putExtra(Intent.EXTRA_TEXT, text),
            null,
        ))
    }

    override fun copy(label: String, value: String) {
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText(label, value))
        if (Build.VERSION.SDK_INT < 33) {   // Android 13+ shows its own confirmation
            android.widget.Toast.makeText(this, getString(R.string.copied), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun setCustomClientId(id: String?): Boolean {
        val ok = SpotifyRemote.setCustomClientId(this, id)
        if (ok) AppLog.log("Spotify client id: " + (SpotifyRemote.customClientId(this)?.let { "own (${it.take(8)}…)" } ?: "built-in"))
        refresh()
        return ok
    }

    override fun setLogToFile(on: Boolean) {
        AppLog.setFileLogging(this, on)
        refresh()
    }

    override fun openWebsite() =
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dermogga.com")))

    override fun shareLog() {
        val f = AppLog.fileForSharing(this)
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.logs", f)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "HU Bridge log ${state.version}")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            getString(R.string.share_log),
        ))
    }

    override fun deleteLogs() {
        val n = AppLog.deleteFiles(this)
        android.widget.Toast.makeText(this, getString(R.string.logs_deleted, n), android.widget.Toast.LENGTH_SHORT).show()
    }

    /** SHA-1 of the APK signing certificate, as Spotify's dashboard wants it (AA:BB:…). */
    private fun signingSha1(): String = try {
        val sig = if (Build.VERSION.SDK_INT >= 28) {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        }
        val d = java.security.MessageDigest.getInstance("SHA-1").digest(sig!!.toByteArray())
        d.joinToString(":") { "%02X".format(it) }
    } catch (e: Exception) {
        "?"
    }

    private companion object {
        const val SPOTIFY = "com.spotify.music"
        const val LOG_LINES = 300
    }
}
