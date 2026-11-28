package app.voxlab.studio

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Crash log: Java exception, error JS, dan jejak "proses terputus" (crash native / OOM / dimatikan sistem). */
object CrashLogger {
    private lateinit var dir: File
    private lateinit var appCtx: Context
    private val logFile get() = File(dir, "crash.log")
    private val flag get() = File(dir, "running.flag")
    private val unseen get() = File(dir, ".unseen")

    fun install(ctx: Context) {
        appCtx = ctx.applicationContext
        dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "crash").apply { mkdirs() }
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { log("CRASH [${t.name}]", Log.getStackTraceString(e)) } catch (_: Throwable) {}
            flag.delete()
            old?.uncaughtException(t, e)
        }
        checkPrevious()
    }

    private fun checkPrevious() {
        if (flag.exists()) {
            log("PROSES TERPUTUS", "Berhenti saat: ${flag.readText()}\n(kemungkinan crash native, RAM habis, atau dimatikan sistem/pengguna)")
            flag.delete()
        }
        if (Build.VERSION.SDK_INT >= 30) try {
            val am = appCtx.getSystemService(ActivityManager::class.java)
            val sp = appCtx.getSharedPreferences("crash", 0)
            val last = sp.getLong("exit_ts", 0L)
            val list = am.getHistoricalProcessExitReasons(null, 0, 5)
            val bad = setOf(ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
            if (last > 0) list.filter { it.timestamp > last && it.reason in bad }
                .forEach { log("EXIT reason=${it.reason}", it.description ?: "-") }
            list.maxOfOrNull { it.timestamp }?.let { sp.edit().putLong("exit_ts", it).apply() }
        } catch (_: Throwable) {}
    }

    /** Tandai tahap berat (mis. inferensi ONNX). Kalau proses mati di sini, tercatat di start berikutnya. */
    fun begin(step: String) { try { flag.writeText(step) } catch (_: Throwable) {} }
    fun end() { flag.delete() }

    @Synchronized fun log(tag: String, msg: String) {
        val head = "=== ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} | $tag | ${Build.MANUFACTURER} ${Build.MODEL} | " +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ${Build.SUPPORTED_ABIS.joinToString()} | " +
            "heap ${Runtime.getRuntime().maxMemory() shr 20}MB\n"
        logFile.appendText(head + msg + "\n\n")
        if (logFile.length() > 300_000) logFile.writeText(logFile.readText().takeLast(200_000))
        unseen.writeText("1")
    }

    fun read(): String = if (logFile.exists()) logFile.readText() else ""
    fun has() = logFile.exists() && logFile.length() > 0
    fun hasUnseen() = unseen.exists()
    fun markSeen() { unseen.delete() }
    fun clear() { logFile.delete(); unseen.delete() }
}
