# VoxLab Studio (Android) — MIT

WebView app yang membungkus editor VoxLab + modul **Voice Conversion RVC offline** (ONNX Runtime) + **crash log**.
Tanpa izin INTERNET, tanpa Google Play Services, minSdk 24 (Android 7+), semua ABI (arm64-v8a, armeabi-v7a, x86, x86_64).

## Build
- GitHub: push ke repo → Actions `build-apk` → unduh artifact APK. (Atau `gradle assembleDebug` dengan Gradle 8.7 + JDK 17.)
- Android Studio: Open folder ini → Sync → Run.
Catatan: belum pernah dikompilasi/diuji oleh pembuatnya; perbaiki error build bila ada.

## Voice Conversion
Tombol 🎙 VC. Impor sendiri (tidak disertakan karena ukuran & lisensi masing-masing model):
1. `HuBERT/ContentVec` ONNX (input waveform 16 kHz; v1 = 256 dim, v2 = 768 dim, harus cocok dengan model suara)
2. Model suara RVC hasil **export ONNX** (input: phone, phone_lengths, pitch, pitchf, ds, rnd)
Pilih sample rate sesuai model (32/40/48 kHz), pilih audio vokal bersih, Konversi → hasil di `Download/VoxLab/<nama>_vc.wav`.
Pitch F0 memakai YIN (bukan RMVPE): bisa salah oktaf; audio dipotong per 15 dtk (bisa ada klik halus di sambungan).

## Crash log
Java exception, error JS, WebView renderer mati, dan "proses terputus" (crash native/RAM habis, lewat penanda tahap + ApplicationExitInfo) dicatat.
Tombol 🐞 muncul bila ada log; dialog otomatis tampil setelah crash. Bisa Bagikan / Salin / Hapus.
File: `Android/data/app.voxlab.studio/files/crash/crash.log`.

## Belum ada
Pemisah vokal (MDX-Net), Supertonic native (VoxLab masih ekspor .py Termux), penyambungan hasil TTS per paragraf → VC.
