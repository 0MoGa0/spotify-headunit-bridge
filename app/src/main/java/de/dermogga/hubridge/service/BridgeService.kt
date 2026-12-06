package de.dermogga.hubridge.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import de.dermogga.hubridge.R
import de.dermogga.hubridge.backend.Backend
import de.dermogga.hubridge.backend.FakeBackend
import de.dermogga.hubridge.backend.SpotifyBackend
import de.dermogga.hubridge.protocol.FramedLink
import de.dermogga.hubridge.protocol.WampRouter
import de.dermogga.hubridge.ui.MainActivity
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Foreground service: registers the SDP record the Kenwood looks for ("Spotify", UUID 7FBE865E-…)
 * and runs one protocol session per incoming RFCOMM connection.
 */
class BridgeService : Service() {

    companion object {
        /** Framing-B service UUID of Spotify 8.6.98; the Kenwood searches for this one. */
        val SERVICE_UUID: UUID = UUID.fromString("7FBE865E-518B-462A-B31B-90ACF6A472FC")
        const val SERVICE_NAME = "Spotify"

        private const val CHANNEL_ID = "bridge"
        private const val NOTIFICATION_ID = 1

        @Volatile
        var running = false
            private set

        /** Name of the connected head unit, null if none. */
        @Volatile
        var headUnit: String? = null
            private set

        private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        /** "Enabled" = the user wants the bridge running; autostart triggers respect this. */
        fun isEnabled(context: Context) = prefs(context).getBoolean("enabled", false)

        /** Returns false if Android refused to start the service (e.g. background start limits). */
        fun start(context: Context, userAction: Boolean = true): Boolean {
            if (userAction) prefs(context).edit().putBoolean("enabled", true).apply()
            val i = Intent(context, BridgeService::class.java)
            return try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
                true
            } catch (e: Exception) {
                AppLog.init(context)
                AppLog.log("Could not start service: ${e.javaClass.simpleName} ${e.message}")
                false
            }
        }

        fun stop(context: Context) {
            prefs(context).edit().putBoolean("enabled", false).apply()
            context.stopService(Intent(context, BridgeService::class.java))
        }
    }

    private var serverSocket: BluetoothServerSocket? = null
    private var acceptThread: Thread? = null
    @Volatile private var stopping = false
    private val activeLinks = java.util.concurrent.CopyOnWriteArraySet<FramedLink>()
    private var backend: Backend? = null

    private fun createBackend(): Backend {
        val fake = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("use_fake", false)
        AppLog.log(if (fake) "Backend: test data" else "Backend: Spotify app")
        return if (fake) FakeBackend(AppLog::log) else SpotifyBackend(this, AppLog::log).also { it.start() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate() {
        super.onCreate()
        Lang.init(this)
        AppLog.init(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(getString(R.string.notif_waiting))
        if (backend == null) backend = createBackend()
        if (acceptThread == null) startServer()
        return START_STICKY
    }

    override fun onDestroy() {
        stopping = true
        running = false
        headUnit = null
        try { serverSocket?.close() } catch (_: IOException) {}
        acceptThread = null
        for (l in activeLinks) l.close()
        activeLinks.clear()
        backend?.close()
        backend = null
        AppLog.log("Service stopped")
        super.onDestroy()
    }

    @SuppressLint("MissingPermission") // checked in MainActivity before starting
    private fun startServer() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            AppLog.log("No Bluetooth adapter")
            stopSelf()
            return
        }
        stopping = false
        running = true
        acceptThread = thread(name = "rfcomm-accept") {
            var failures = 0
            while (!stopping) {
                try {
                    if (serverSocket == null) {
                        serverSocket = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                        AppLog.log("SDP record registered: \"$SERVICE_NAME\" $SERVICE_UUID")
                        failures = 0
                    }
                    val socket = serverSocket!!.accept()
                    val dev = socket.remoteDevice
                    AppLog.log("RFCOMM connection from ${dev.name ?: "?"}")
                    headUnit = dev.name ?: "Head Unit"
                    updateNotification(getString(R.string.notif_connected, headUnit))
                    val link = FramedLink(socket.inputStream, socket.outputStream, AppLog::log)
                    val router = WampRouter(link, backend!!, AppLog::log)
                    activeLinks += link
                    router.start()
                    val routerOnClosed = link.onClosed
                    link.onClosed = {
                        activeLinks -= link
                        if (activeLinks.isEmpty()) headUnit = null
                        routerOnClosed?.invoke()
                        try { socket.close() } catch (_: IOException) {}
                        if (!stopping) updateNotification(getString(R.string.notif_waiting))
                    }
                } catch (e: IOException) {
                    if (stopping) break
                    // Typically Bluetooth is off: retry quietly until it is back.
                    if (failures++ % 20 == 0) AppLog.log("Bluetooth server not available (${e.message}); retrying every 3 s")
                    try { serverSocket?.close() } catch (_: IOException) {}
                    serverSocket = null
                    try { Thread.sleep(3000) } catch (_: InterruptedException) {}
                } catch (e: SecurityException) {
                    AppLog.log("Missing Bluetooth permission: ${e.message}")
                    break
                }
            }
        }
    }

    private fun goForeground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val n = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}
