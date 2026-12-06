package de.dermogga.hubridge.service

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory log for the UI. Optionally (setting "save log files", off by default) also a file
 * per app start in /sdcard/Android/data/de.dermogga.hubridge/files/logs/.
 */
object AppLog {
    private const val MAX_LINES = 2000
    private val lines = ArrayDeque<String>()
    private var writer: FileWriter? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    var listener: ((String) -> Unit)? = null
    var file: File? = null
        private set

    private const val PREF = "log_to_file"
    private var initialized = false

    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun dir(c: Context) = File(c.getExternalFilesDir(null), "logs")

    fun fileLoggingEnabled(c: Context) = prefs(c).getBoolean(PREF, false)

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            log("CRASH in thread ${t.name}: ${Log.getStackTraceString(e)}")
            previous?.uncaughtException(t, e)
        }
        if (fileLoggingEnabled(context)) openFile(context)
        log("HU Bridge ${appVersion(context)} · ${deviceInfo()}")
    }

    fun deviceInfo() = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · " +
        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"

    fun appVersion(c: Context): String =
        try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }

    /** File to share: the current log file, or (file logging off) the in-memory log written to cache. */
    @Synchronized
    fun fileForSharing(c: Context): File {
        file?.takeIf { it.exists() }?.let { writer?.flush(); return it }
        val d = File(c.cacheDir, "logs").apply { mkdirs() }
        val f = File(d, "hubridge_log.txt")
        f.writeText(
            "HU Bridge ${appVersion(c)} · ${deviceInfo()}\n" +
                "(file logging was off: only the log since the app started)\n\n" +
                lines.joinToString("\n") + "\n"
        )
        return f
    }

    @Synchronized
    fun setFileLogging(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(PREF, on).apply()
        if (on) {
            if (writer == null) {
                openFile(c)
                // Start the file with what happened so far.
                writer?.let { w -> try { lines.forEach { w.write(it); w.write("\n") }; w.flush() } catch (_: Exception) {} }
            }
        } else {
            try { writer?.close() } catch (_: Exception) {}
            writer = null
            file = null
        }
    }

    /** Deletes all log files except the one currently being written. */
    @Synchronized
    fun deleteFiles(c: Context): Int =
        dir(c).listFiles()?.filter { it != file && it.delete() }?.size ?: 0

    private fun openFile(c: Context) {
        val d = dir(c).apply { mkdirs() }
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        file = File(d, "bridge_$name.txt")
        writer = try { FileWriter(file, true) } catch (_: Exception) { null }
    }

    @Synchronized
    fun log(msg: String) {
        val line = timeFmt.format(Date()) + "  " + msg
        Log.i("HuBridge", msg)
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        writer?.let {
            try { it.write(line); it.write("\n"); it.flush() } catch (_: Exception) {}
        }
        listener?.invoke(line)
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()
}
