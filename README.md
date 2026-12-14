# INDOF1 Mobile App (Android)

Aplikasi Android resmi untuk **INDOF1** (`https://indof1.my.id`) — *Feel Every Lap*.

## Fitur Utama
- **Terhubung Langsung ke Web INDOF1 (`https://indof1.my.id`)**: mendukung Live Streaming, Replay Archive, Live Driver Tracking, Race Control, Insiden Trek, Team Radio + Transkrip ID, dan Live Chat.
- **Animasi Loading & Logo INDOF1**: layar pembuka gelap motorsport lengkap dengan logo vektor INDOF1, urutan animasi **5 lampu start F1**, progress bar, dan transisi halus.
- **Deteksi Offline Real-Time (`NetworkMonitor`)**: memantau koneksi Wi-Fi / seluler secara langsung via `ConnectivityManager.NetworkCallback`. Jika internet terputus, langsung muncul UI Offline khusus lengkap dengan tombol **Coba Lagi** & **Pengaturan Jaringan**, lalu otomatis tersambung kembali saat online.
- **Session Cookie Login Tersimpan Permanen**: `CookieManager` + `flush()` otomatis saat halaman selesai dimuat, pause, stop, dan keluar aplikasi — sesi login 30 hari (`indof1_session`) tetap tersimpan meski aplikasi ditutup.
- **Video Fullscreen Landscape & Upload Foto Profil**: mendukung layar penuh otomatis landscape saat menonton balapan, serta native file picker untuk ganti foto profil.
- **Auto-Build APK via GitHub Actions**: setiap push ke branch `main` otomatis membangun file `.apk` siap pasang di tab **Actions → Artifacts**.

## Cara Build APK
### 1. Otomatis lewat GitHub Actions (Tanpa Install Android Studio)
1. Push repositori ini ke GitHub.
2. Buka tab **Actions** → pilih workflow **Build INDOF1 Android APK**.
3. Unduh file APK dari bagian **Artifacts** (`INDOF1-release-apk` atau `INDOF1-debug-apk`).

### 2. Lokal lewat Android Studio / Gradle
1. Buka folder `/root/apkindof1` di **Android Studio** (JDK 17, Android SDK 35).
2. Klik **Build → Build Bundle(s) / APK(s) → Build APK(s)** atau jalankan:
   ```bash
   gradle assembleRelease
   ```
3. File APK tersedia di `app/build/outputs/apk/release/`.
