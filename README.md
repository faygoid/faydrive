# FayDrive ☁️

**Telegram kamu, cloud kamu.**

FayDrive adalah aplikasi Android untuk menyimpan file di **channel privat dan
Pesan Tersimpan akun Telegram kamu sendiri** — seperti Google Drive, tapi
gudangnya Telegram kamu. Tidak ada server FayDrive di tengah: aplikasi
berbicara langsung ke Telegram lewat **TDLib**, pustaka resmi Telegram.

## Fitur

- 🔐 Login akun Telegram sendiri: nomor HP, kode verifikasi, dan password
  verifikasi dua langkah (2FA) bila ada
- 📁 Folder = channel privat tempat kamu admin + Pesan Tersimpan
- ＋ Buat folder baru (channel privat) langsung dari aplikasi
- ⬆ Upload file (bisa banyak sekaligus) dengan indikator progres
- ⬇ Unduh file ke folder `Download/FayDrive` di HP, dengan progres
- 👁 Preview di aplikasi: foto, video, audio, PDF, dan file teks
- ↗ Dokumen/arsip dibuka dengan aplikasi lain di HP
- 🔍 Cari file di dalam folder
- 🗂 Filter per jenis: Semua, Dokumen, Foto, Video, Audio, Arsip
- ▦ Tampilan daftar atau kotak (grid)
- 🗑 Hapus file dari folder
- 🌙 Mode gelap (bawaan) dan mode terang
- 📶 Indikator status koneksi Telegram

## Cara pakai

1. Pasang APK dari halaman **Releases** (Android 8.0 ke atas, HP 64-bit/arm64).
2. Buat kunci aplikasi Telegram milikmu sendiri (gratis, sekali saja):
   buka [my.telegram.org](https://my.telegram.org) → login → **API development
   tools** → isi nama aplikasi bebas → salin `api_id` dan `api_hash`.
3. Masukkan `api_id` + `api_hash` di FayDrive, lalu login dengan nomor HP,
   kode verifikasi, dan password 2FA bila ada.
4. Pilih folder (atau buat baru), lalu upload file pertamamu.

`api_id`/`api_hash` dan sesi login disimpan **terenkripsi di HP ini saja**
(AES-256-GCM, kunci di Android KeyStore; database TDLib juga terenkripsi).
Tidak ada kredensial yang ditanam di aplikasi ini — setiap pengguna memakai
kuncinya sendiri.

## Batas & peringatan penting

- ⚠ **Batas per file mengikuti aturan Telegram: 2 GB** (4 GB dengan Telegram
  Premium). Penyimpanan total mengikuti kebijakan Telegram, bukan janji
  "tanpa batas" mutlak.
- ⚠ Pakai **akunmu sendiri** dan patuhi aturan Telegram. Jangan pakai untuk
  menyebar konten ilegal atau melanggar hak cipta.
- ⚠ File yang sangat penting **tetap simpan cadangannya di tempat lain**.
  Kalau akun Telegram hilang/diblokir, file di dalamnya ikut hilang.
- ⚠ Jangan pernah memberikan kode verifikasi Telegram ke siapa pun.
- ℹ Aplikasi independen, **tidak berafiliasi dengan Telegram**. Nama, logo,
  dan aset FayDrive dibuat sendiri; aplikasi sejenis di Play Store hanya
  jadi referensi standar fitur.

## Teknologi

- Kotlin + tampilan native Android (tanpa framework UI berat)
- [TDLib](https://core.telegram.org/tdlib) 1.8.56 (AAR siap pakai dari
  [tdlibx/td](https://github.com/tdlibx/td) lewat JitPack)
- minSdk 26 (Android 8.0), targetSdk 34, khusus `arm64-v8a`
- Izin seminimal mungkin: internet + status jaringan
  (tulis storage hanya untuk Android 9 ke bawah)

## Struktur proyek

```
faydrive/
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── java/id/faygo/faydrive/
│   │   ├── MainActivity.kt   # seluruh layar: login, folder, file, preview, pengaturan
│   │   ├── TdEngine.kt       # mesin TDLib: login, folder, upload/download, cari, hapus
│   │   ├── Vault.kt          # penyimpanan rahasia terenkripsi (Android KeyStore)
│   │   └── ShareProvider.kt  # membuka file dengan aplikasi lain tanpa izin storage
│   └── res/                  # tema + ikon
├── .github/workflows/build-release.yml  # build APK + terbitkan Release
└── README.md
```

Tidak ada database lokal buatan sendiri: indeks file adalah riwayat pesan
channel itu sendiri di Telegram, dan cache/sesi dikelola TDLib dalam database
lokal terenkripsi di HP.

## Build sendiri

Butuh JDK 17 + Android SDK 34:

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Lisensi

MIT untuk kode FayDrive. TDLib berlisensi BSL-1.0 (lihat proyek TDLib).
