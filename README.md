# MusangAPI v1.0.0 (client Android)

Aplikasi Android dari NOL (bukan clone kode/aset aplikasi lain).
Nama: MusangAPI — client untuk server MusangAPI/GemuseAPI.

- Package: `com.ngewed.musangapi`, versionCode 1, versionName 1.0.0
- minSdk 24, targetSdk 34, compileSdk 34, izin INTERNET saja
- WebView Android standar (tanpa GeckoView) — APK kecil
- Tema ngewed clone: bg `#0A1628`, kartu `#16233F`, aksen `#FFD54F`

## Yang dilakukan aplikasi ini (dan yang TIDAK)

**Dilakukan:**
- Membuka UI chat server MusangAPI (`/chat`) lewat WebView.
- Alamat server bisa diubah user (tombol "Server"), tersimpan di
  SharedPreferences. Default: `127.0.0.1:18610`.
- Indikator status server: GET `/healthz` di thread latar setiap 30 detik,
  tampil "● Server jalan" (hijau) atau "● Server mati" (merah).
  Tidak pernah memblokir UI.
- Tombol muat ulang (↻) untuk memuat ulang chat + cek status lagi.

**TIDAK dilakukan:**
- Bukan server — tidak ada Python/server yang di-bundle di APK.
- Akun muse.ai diatur di server (lewat `gemuse login` di Termux), bukan di APK.
- Tanpa kredensial, password, atau API key di mana pun.
- Tanpa login otomatis.

## Cara pakai
1. Nyalakan server MusangAPI di Termux HP ini (`gemuse start`) atau di VPS.
2. Buka aplikasi MusangAPI — chat server langsung tampil.
3. Kalau server di alamat lain, tekan "Server" dan isi host:port
   (contoh: `192.168.1.5:18610`).

## Build
Gradle daemon tidak bisa berkomunikasi di VM ini, jadi dipakai jalur manual
yang sama seperti ngewed-flow-app: Java + framework Android saja,
tanpa dependensi eksternal.

```bash
./manual-build.sh   # hasil: build-manual/app-debug.apk + ~/workspace/your_files/musangapi.apk
```

APK final: `~/workspace/your_files/musangapi.apk`

## Keterbatasan (jujur)
- Tidak ada device/emulator di VM: tampilan runtime dan WebView di HP
  belum diuji — perlu dicek abdil di HP (server harus jalan dulu di Termux).
- APK ditandatangani keystore debug (unsigned release tidak dibuat).
- Kalau server mati, WebView menampilkan halaman error-nya sendiri dan
  pill status menunjukkan "Server mati".
