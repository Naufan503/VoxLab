package app.voxlab.studio

import ai.onnxruntime.*
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.*

/**
 * Voice conversion RVC (ONNX) on-device. Model diimpor pengguna:
 *   hubert.onnx = ContentVec/HuBERT (input waveform 16k), voice.onnx = synthesizer RVC hasil export ONNX.
 * F0 memakai YIN murni Kotlin (tanpa model tambahan). Kualitas di bawah RMVPE; bisa diganti nanti.
 */
class VcEngine(ctx: Context) {
    val dir = File(ctx.filesDir, "models").apply { mkdirs() }
    fun model(slot: String) = File(dir, "$slot.onnx")

    private class FA { var a = FloatArray(1 shl 16); var n = 0
        fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v } }

    fun decode(f: File): Pair<FloatArray, Int> {
        val ex = MediaExtractor(); ex.setDataSource(f.absolutePath)
        var ti = -1
        for (i in 0 until ex.trackCount) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")) { ti = i; break }
        require(ti >= 0) { "Tidak ada track audio di file ini" }
        ex.selectTrack(ti)
        val fmt = ex.getTrackFormat(ti)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val out = FA(); val info = MediaCodec.BufferInfo(); var inDone = false; var done = false
        try {
            while (!done) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!
                    b.position(info.offset); b.limit(info.offset + info.size); b.order(ByteOrder.LITTLE_ENDIAN)
                    val sb = b.asShortBuffer()
                    while (sb.remaining() >= ch) { var s = 0f; for (c in 0 until ch) s += sb.get(); out.add(s / ch / 32768f) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f2 = codec.outputFormat; sr = f2.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f2.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
        } finally { codec.stop(); codec.release(); ex.release() }
        return out.a.copyOf(out.n) to sr
    }

    fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to) return x
        val r = from.toDouble() / to; val n = (x.size / r).toInt(); val o = FloatArray(n)
        for (i in 0 until n) {
            val p = i * r; val s = p.toInt()
            if (r > 1) { val e = min(x.size, max(s + 1, (p + r).toInt())); var sum = 0f; for (k in s until e) sum += x[k]; o[i] = sum / (e - s) }
            else { val fr = (p - s).toFloat(); o[i] = x[s] * (1 - fr) + x[min(s + 1, x.size - 1)] * fr }
        }
        return o
    }

    /** YIN, hop 160 @16k (100 fps). 0 = unvoiced. */
    fun f0(x: FloatArray, frames: Int): FloatArray {
        val w = 320; val t0 = 20; val t1 = 320; val off = 200
        val pad = FloatArray(x.size + w + t1 + 2 * off); System.arraycopy(x, 0, pad, off, x.size)
        val raw = FloatArray(frames); val d = FloatArray(t1 + 1); val cm = FloatArray(t1 + 1)
        for (f in 0 until frames) {
            val s = f * 160 + off - w / 2
            if (s < 0 || s + w + t1 >= pad.size) continue
            var e = 0.0; for (j in 0 until w) e += pad[s + j] * pad[s + j]
            if (sqrt(e / w) < 0.008) continue
            for (tau in 1..t1) { var sum = 0f; for (j in 0 until w) { val df = pad[s + j] - pad[s + j + tau]; sum += df * df }; d[tau] = sum }
            var run = 0f
            for (tau in 1..t1) { run += d[tau]; cm[tau] = if (run > 0f) d[tau] * tau / run else 1f }
            var tau = t0; var pick = -1
            while (tau < t1) { if (cm[tau] < 0.15f) { while (tau + 1 < t1 && cm[tau + 1] < cm[tau]) tau++; pick = tau; break }; tau++ }
            if (pick < 0) { var m = t0; for (k in t0..t1) if (cm[k] < cm[m]) m = k; if (cm[m] < 0.35f) pick = m }
            if (pick > 0) raw[f] = 16000f / pick
        }
        val o = raw.copyOf()
        for (i in 1 until frames - 1) o[i] = listOf(raw[i - 1], raw[i], raw[i + 1]).sorted()[1]
        return o
    }

    private fun tensorF(env: OrtEnvironment, a: FloatArray, vararg s: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(a), s)
    private fun tensorL(env: OrtEnvironment, a: LongArray, vararg s: Long) = OnnxTensor.createTensor(env, LongBuffer.wrap(a), s)

    private fun chunk(env: OrtEnvironment, hub: OrtSession, syn: OrtSession, seg: FloatArray, semis: Float, sid: Long, rnd: Random): FloatArray {
        val toClose = ArrayList<AutoCloseable>()
        try {
            val hName = hub.inputNames.first()
            val rank = (hub.inputInfo[hName]!!.info as TensorInfo).shape.size
            val hIn = if (rank == 2) tensorF(env, seg, 1, seg.size.toLong()) else tensorF(env, seg, 1, 1, seg.size.toLong())
            toClose += hIn
            val hr = hub.run(mapOf(hName to hIn)); toClose += hr
            val hv = hr[0] as OnnxTensor; val sh = hv.info.shape
            val t = sh[1].toInt(); val dim = sh[2].toInt()
            val feats = FloatArray(t * dim); hv.floatBuffer.get(feats)
            val want = (syn.inputInfo["phone"]?.info as? TensorInfo)?.shape?.getOrNull(2) ?: dim.toLong()
            require(want < 0 || want.toInt() == dim) { "Dimensi fitur HuBERT ($dim) tidak cocok dengan model suara ($want). Pakai HuBERT v1 (256) / v2 (768) sesuai model." }

            val p = 2 * t
            val phone = FloatArray(p * dim); for (i in 0 until p) System.arraycopy(feats, (i / 2) * dim, phone, i * dim, dim)
            val f = f0(seg, p); val k = 2.0.pow(semis / 12.0).toFloat()
            val pitchf = FloatArray(p) { f[it] * k }
            val mMin = 1127.0 * ln(1 + 50.0 / 700); val mMax = 1127.0 * ln(1 + 1100.0 / 700)
            val coarse = LongArray(p) {
                if (pitchf[it] <= 0f) 1L else {
                    val m = 1127.0 * ln(1 + pitchf[it] / 700)
                    ((m - mMin) * 254 / (mMax - mMin) + 1).coerceIn(1.0, 255.0).roundToLong() }
            }
            val noise = FloatArray(192 * p) { (rnd.nextGaussian() * 0.66666).toFloat() }
            val inputs = HashMap<String, OnnxTensor>()
            for (n in syn.inputNames) {
                val tn = when (n) {
                    "phone" -> tensorF(env, phone, 1, p.toLong(), dim.toLong())
                    "phone_lengths" -> tensorL(env, longArrayOf(p.toLong()), 1)
                    "pitch" -> tensorL(env, coarse, 1, p.toLong())
                    "pitchf" -> tensorF(env, pitchf, 1, p.toLong())
                    "ds" -> tensorL(env, longArrayOf(sid), 1)
                    "rnd" -> tensorF(env, noise, 1, 192, p.toLong())
                    else -> error("Input model suara tidak dikenal: '$n' (ada: ${syn.inputNames}). Perlu export RVC-ONNX standar.")
                }
                toClose += tn; inputs[n] = tn
            }
            val sr = syn.run(inputs); toClose += sr
            val ob = (sr[0] as OnnxTensor).floatBuffer
            return FloatArray(ob.remaining()).also { ob.get(it) }
        } finally { toClose.asReversed().forEach { try { it.close() } catch (_: Throwable) {} } }
    }

    fun convert(src: File, out: File, semis: Float, outSr: Int, sid: Long, prog: (Int, String) -> Unit) {
        require(model("hubert").exists()) { "Model HuBERT/ContentVec belum diimpor" }
        require(model("voice").exists()) { "Model suara RVC (.onnx) belum diimpor" }
        prog(2, "Membaca audio…")
        CrashLogger.begin("VC decode")
        val (pcm, sr0) = decode(src)
        val x = resample(pcm, sr0, 16000)
        require(x.size > 8000) { "Audio terlalu pendek" }
        val env = OrtEnvironment.getEnvironment()
        val so = OrtSession.SessionOptions().apply { setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors())) }
        val rnd = Random(1); val parts = ArrayList<FloatArray>()
        val step = 16000 * 15; val ranges = ArrayList<IntArray>()
        var s = 0; while (s < x.size) { ranges += intArrayOf(s, min(x.size, s + step)); s += step }
        if (ranges.size > 1 && ranges.last()[1] - ranges.last()[0] < 8000) { val l = ranges.removeAt(ranges.size - 1); ranges.last()[1] = l[1] }
        env.createSession(model("hubert").absolutePath, so).use { hub ->
            env.createSession(model("voice").absolutePath, so).use { syn ->
                ranges.forEachIndexed { i, r ->
                    prog(5 + 90 * i / ranges.size, "Konversi bagian ${i + 1}/${ranges.size}…")
                    CrashLogger.begin("VC inferensi ${i + 1}/${ranges.size}")
                    parts += chunk(env, hub, syn, x.copyOfRange(r[0], r[1]), semis, sid, rnd)
                }
            }
        }
        CrashLogger.end()
        prog(97, "Menulis WAV…")
        val total = parts.sumOf { it.size }; val all = FloatArray(total); var o = 0
        for (p in parts) { System.arraycopy(p, 0, all, o, p.size); o += p.size }
        val peak = all.maxOfOrNull { abs(it) } ?: 1f; val g = if (peak > 0.95f) 0.95f / peak else 1f
        writeWav(out, all, outSr, g)
        prog(100, "Selesai")
    }

    private fun writeWav(f: File, x: FloatArray, sr: Int, g: Float) {
        RandomAccessFile(f, "rw").use { w ->
            w.setLength(0)
            val b = ByteBuffer.allocate(44 + x.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + x.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(sr).putInt(sr * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(x.size * 2)
            for (v in x) b.putShort((v * g * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
            w.write(b.array())
        }
    }
}
