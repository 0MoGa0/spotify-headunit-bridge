package de.dermogga.hubridge.service

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory log for the UI plus a file per app start in
 * /sdcard/Android/data/de.dermogga.hubridge/files/logs/ (adb pull-able).
 */
object AppLog {
    private const val MAX_LINES = 2000
    private val lines = ArrayDeque<String>()
    private var writer: FileWriter? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    var listener: ((String) -> Unit)? = null
    var file: File? = null
        private set

    @Synchronized
    fun init(context: Context) {
        if (writer != null) return
        val dir = File(context.getExternalFilesDir(null), "logs").apply { mkdirs() }
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        file = File(dir, "bridge_$name.txt")
        writer = try { FileWriter(file, true) } catch (_: Exception) { null }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            log("CRASH in thread ${t.name}: ${Log.getStackTraceString(e)}")
            previous?.uncaughtException(t, e)
        }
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
