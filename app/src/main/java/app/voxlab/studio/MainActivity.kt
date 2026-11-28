package app.voxlab.studio

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.webkit.*
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import org.json.JSONObject
import java.io.File

class MainActivity : ComponentActivity() {
    lateinit var web: WebView
    lateinit var vc: VcEngine
    private var fcb: ValueCallback<Array<Uri>>? = null
    private var slot = ""

    private val chooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fcb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data)); fcb = null
    }
    private val modelPick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) copyIn(u, vc.model(slot), "model") }
    private val srcPick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { copyIn(u, File(cacheDir, "vc_src.bin"), "source"); getSharedPreferences("vc", 0).edit().putString("src", nameOf(u)).apply() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        CrashLogger.install(this)
        vc = VcEngine(this)
        if (Build.VERSION.SDK_INT <= 28) requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        web = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = true
                mediaPlaybackRequiresUserGesture = false
            }
            addJavascriptInterface(Bridge(this@MainActivity), "Android")
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                    fcb?.onReceiveValue(null); fcb = cb
                    return try { chooser.launch(p.createIntent()); true } catch (e: Throwable) { fcb = null; false }
                }
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) CrashLogger.log("JS console", "${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                    CrashLogger.log("WEBVIEW renderer mati", "crash=${d.didCrash()} prioritas=${d.rendererPriorityAtExit()}")
                    recreate(); return true
                }
            }
            loadUrl("file:///android_asset/www/index.html")
        }
        setContentView(web)
        if (CrashLogger.hasUnseen()) web.postDelayed({ showCrash() }, 600)
    }

    override fun onDestroy() { fcb?.onReceiveValue(null); super.onDestroy() }

    fun toast(m: String) = runOnUiThread { Toast.makeText(this, m, Toast.LENGTH_LONG).show() }
    fun emit(type: String, msg: String) = runOnUiThread {
        web.evaluateJavascript("window.__vc&&window.__vc.ev(${JSONObject.quote(type)},${JSONObject.quote(msg)})", null)
    }
    fun srcName(): String = getSharedPreferences("vc", 0).getString("src", "") ?: ""

    fun pickModel(s: String) { slot = s; modelPick.launch(arrayOf("*/*")) }
    fun pickSource() { srcPick.launch(arrayOf("audio/*", "video/*")) }

    private fun nameOf(u: Uri): String = try {
        contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null }
    } catch (_: Throwable) { null } ?: "file"

    private fun copyIn(u: Uri, dest: File, kind: String) {
        Thread {
            try {
                emit("progress", "0|Menyalin ${nameOf(u)}…")
                contentResolver.openInputStream(u)!!.use { i -> dest.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
                emit(kind, nameOf(u))
            } catch (e: Throwable) { CrashLogger.log("COPY", e.stackTraceToString()); emit("error", "Gagal menyalin: ${e.message}") }
        }.start()
    }

    fun convert(semis: Float, sr: Int) {
        val src = File(cacheDir, "vc_src.bin")
        if (!src.exists()) { emit("error", "Pilih audio sumber dulu"); return }
        Thread {
            try {
                val out = File(cacheDir, "vc_out.wav")
                vc.convert(src, out, semis, sr, 0L) { p, m -> emit("progress", "$p|$m") }
                val base = srcName().substringBeforeLast('.').ifEmpty { "voxlab" }
                val saved = saveDownload(out, "${base}_vc.wav", "audio/wav")
                emit("done", saved)
            } catch (e: Throwable) {
                CrashLogger.end(); CrashLogger.log("VC", e.stackTraceToString())
                emit("error", (e.message ?: e.javaClass.simpleName) + (if (e is OutOfMemoryError) " (RAM habis, coba audio lebih pendek)" else ""))
            }
        }.start()
    }

    fun saveDownload(src: File, name: String, mime: String): String {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/VoxLab")
                }
                val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                contentResolver.openOutputStream(u)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
            } else {
                val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "VoxLab").apply { mkdirs() }
                src.copyTo(File(d, name), true)
            }
            return "Download/VoxLab/$name"
        } catch (e: Throwable) {
            CrashLogger.log("SAVE→fallback", e.stackTraceToString())
            val d = File(getExternalFilesDir(null) ?: filesDir, "out").apply { mkdirs() }
            src.copyTo(File(d, name), true); return d.absolutePath + "/" + name
        }
    }

    fun showCrash() {
        val tv = TextView(this).apply {
            text = CrashLogger.read().ifEmpty { "(log kosong)" }; textSize = 11f; typeface = Typeface.MONOSPACE
            setTextIsSelectable(true); setPadding(24, 24, 24, 24)
        }
        CrashLogger.markSeen()
        AlertDialog.Builder(this).setTitle("Crash log").setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Bagikan") { _, _ ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, CrashLogger.read().takeLast(60_000)), "Bagikan log"))
            }
            .setNeutralButton("Salin") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("log", CrashLogger.read()))
                toast("Log disalin")
            }
            .setNegativeButton("Hapus") { _, _ -> CrashLogger.clear() }
            .setOnDismissListener { }.show()
    }
}
