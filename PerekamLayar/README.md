# Perekam Layar (Android)

Aplikasi Android sederhana untuk merekam layar HP, ditulis dengan Kotlin.

## Fitur

- Rekam layar menjadi video MP4 (H.264)
- Pilihan kualitas: 720p, 1080p, atau resolusi asli layar
- Pilihan 30 / 60 fps
- Suara mikrofon (opsional)
- Hitung mundur 3 detik sebelum merekam (opsional)
- Jeda / lanjut / stop dari notifikasi
- Daftar hasil rekaman dengan thumbnail: putar, bagikan, hapus
- Video tersimpan di `Movies/PerekamLayar` dan muncul di Galeri
- Mendukung Android 8.0 sampai Android 15

> Catatan: Android tidak mengizinkan aplikasi biasa merekam suara internal
> semua aplikasi lewat MediaRecorder, jadi pilihan suara di sini adalah mikrofon.

## Cara mendapatkan APK (tanpa komputer, lewat GitHub)

1. Buat akun di github.com (gratis), lalu buat repository baru (mis. `perekam-layar`).
2. Ekstrak ZIP proyek ini, lalu unggah **semua isinya** (termasuk folder `.github`)
   ke repository lewat tombol **Add file → Upload files**.
   - Jika folder `.github` tidak ikut terunggah dari HP, buat file baru bernama
     `.github/workflows/build-apk.yml` lewat **Add file → Create new file**
     dan tempel isi file tersebut.
3. Buka tab **Actions**. Build berjalan otomatis (sekitar 3–6 menit).
4. Setelah centang hijau, buka build tersebut dan unduh **PerekamLayar-APK**
   di bagian *Artifacts*. Ekstrak, lalu pasang file `app-release.apk` di HP
   (izinkan "Instal dari sumber tidak dikenal").

## Cara build di komputer (Android Studio)

1. Buka folder proyek ini di Android Studio (versi Ladybug atau lebih baru).
2. Tunggu proses Gradle Sync selesai.
3. Pilih **Build → Build App Bundle(s) / APK(s) → Build APK(s)**,
   atau sambungkan HP dan tekan tombol **Run ▶**.

## Struktur kode

| File | Fungsi |
|---|---|
| `MainActivity.kt` | Layar utama: tombol rekam, pengaturan, daftar rekaman |
| `RecorderService.kt` | Foreground service yang merekam (MediaProjection + MediaRecorder) |
| `RecorderState.kt` | Status perekaman yang dibagikan ke UI |
| `RecordingsRepo.kt` | Membaca daftar video dari MediaStore |
| `RecordingsAdapter.kt` | Tampilan daftar rekaman + thumbnail |
| `Prefs.kt` | Menyimpan pengaturan |

## Catatan untuk Play Store

APK release saat ini ditandatangani dengan kunci debug agar langsung bisa dipasang.
Sebelum unggah ke Play Store, buat keystore sendiri dan atur `signingConfig`
di `app/build.gradle.kts`.
