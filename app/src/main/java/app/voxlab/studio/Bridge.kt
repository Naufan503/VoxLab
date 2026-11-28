package app.voxlab.studio

import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import android.util.Base64

class Bridge(private val a: MainActivity) {
    private var saveOut: FileOutputStream? = null
    private var saveFile: File? = null
    private var saveName = ""; private var saveMime = ""

    @JavascriptInterface fun jsError(m: String) { CrashLogger.log("JS", m) }
    @JavascriptInterface fun hasCrash() = CrashLogger.has()
    @JavascriptInterface fun openCrash() { a.runOnUiThread { a.showCrash() } }

    @JavascriptInterface fun importModel(slot: String) { a.runOnUiThread { a.pickModel(slot) } }
    @JavascriptInterface fun pickSource() { a.runOnUiThread { a.pickSource() } }
    @JavascriptInterface fun status(): String = JSONObject().apply {
        put("hubert", a.vc.model("hubert").let { if (it.exists()) it.length() else 0L })
        put("voice", a.vc.model("voice").let { if (it.exists()) it.length() else 0L })
        put("src", a.srcName())
    }.toString()
    @JavascriptInterface fun convert(semis: Float, sr: Int) { a.convert(semis, sr) }

    // simpan blob dari JS secara bertahap (aman untuk file besar)
    @JavascriptInterface fun beginSave(name: String, mime: String) {
        saveName = name; saveMime = mime
        saveFile = File(a.cacheDir, "save.tmp").also { it.delete() }; saveOut = FileOutputStream(saveFile!!)
    }
    @JavascriptInterface fun chunk(b64: String) { saveOut?.write(Base64.decode(b64, Base64.DEFAULT)) }
    @JavascriptInterface fun endSave() {
        saveOut?.close(); saveOut = null
        val f = saveFile ?: return
        try { a.toast("Tersimpan: " + a.saveDownload(f, saveName, saveMime)) }
        catch (e: Throwable) { CrashLogger.log("SAVE", e.stackTraceToString()); a.toast("Gagal menyimpan: ${e.message}") }
        f.delete()
    }
}
