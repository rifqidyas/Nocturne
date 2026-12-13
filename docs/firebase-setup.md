# Menyiapkan akun Nocturne (Firebase)

Akun Nocturne menyinkronkan playlist dan lagu yang disukai antara HP dan Windows. Datanya
disimpan di proyek Firebase milik Anda sendiri, dengan paket gratis (Spark). Panduan ini
dikerjakan sekali saja. Setelah itu isi file `firebase.properties`, lalu build ulang
Nocturne.

Tanpa `firebase.properties`, Nocturne tetap bisa di-build dan dipakai seperti biasa. Di
Pengaturan, kartu "Akun Nocturne" hanya bertuliskan "Belum tersedia di versi ini".

> Jangan upgrade proyek ke paket Blaze (berbayar). Selama tetap di Spark, tidak ada tagihan.
> Kalau kuota gratis habis, sinkronisasi berhenti sementara, tetapi aplikasi tetap jalan.

## 1. Buat proyek

1. Buka <https://console.firebase.google.com> dan masuk dengan akun Google Anda.
2. **Create a project**, beri nama misalnya `Nocturne`.
3. Google Analytics tidak diperlukan dan boleh dimatikan. Lalu **Create project**.

## 2. Authentication (cara masuk)

1. Menu **Build → Authentication → Get started**.
2. Tab **Sign-in method**:
   - **Email/Password**: aktifkan tombol pertama saja (bukan "Email link"), lalu **Save**.
   - **Add new provider → Google**: aktifkan, pilih *support email*, lalu **Save**.
3. Buka lagi provider **Google**, bagian **Web SDK configuration**. Salin **Web client ID**
   ke `googleWebClientId`.
4. (Opsional) Tab **Templates**: ubah bahasa email reset password ke Bahasa Indonesia.

## 3. Realtime Database (tempat playlist disimpan)

1. Menu **Build → Realtime Database → Create Database**.
2. Lokasi: **Singapore (asia-southeast1)**, yang paling dekat dengan Indonesia.
3. Pilih **Start in locked mode**, lalu **Enable**.
4. Salin alamat database di bagian atas tab **Data** (berakhiran `firebasedatabase.app`)
   ke `databaseUrl`.
5. Tab **Rules**: hapus isinya, tempel isi file [`firebase/database.rules.json`](../firebase/database.rules.json),
   lalu **Publish**. Aturan ini membuat setiap orang hanya bisa membaca dan menulis datanya
   sendiri.

## 4. Aplikasi Android dan Web API Key

Langkah ini diperlukan agar "Lanjutkan dengan Google" di HP berfungsi.

1. Klik ikon roda gigi → **Project settings**, tab **General**. Di konsol yang baru,
   **Web API Key** baru muncul setelah ada aplikasi terdaftar.
2. Di **Your apps**, klik ikon **`</>`** (Web), beri nama `Nocturne`, jangan centang
   Firebase Hosting, lalu **Register app**. Dari kode `firebaseConfig` yang muncul, salin
   `apiKey` (diawali `AIza`) ke `apiKey`. Jangan pakai kunci dari aplikasi Android: kunci
   itu dikunci untuk HP Android saja, sehingga versi Windows akan ditolak.
3. Di **Your apps**, klik **Add app → Android**:
   - Package name: `dev.nocturne.music`
   - App nickname: `Nocturne Android`
   - **Register app**. File `google-services.json` tidak perlu diunduh; lewati sampai selesai.
4. Pada aplikasi Android itu, klik **Add fingerprint** dan masukkan dua sidik jari
   sertifikat rilis Nocturne:
   - SHA-1: `EF:C9:6E:DD:81:06:FF:14:1C:3D:07:7A:3D:D0:7B:9A:F8:59:7E:16`
   - SHA-256: `8F:5E:60:29:19:32:09:2F:53:D4:47:F0:9C:8B:1D:49:D3:06:45:25:79:53:21:43:EE:B7:82:1D:B4:AF:EE:91`

## 5. Login Google di Windows

Windows membuka login Google di browser. Untuk itu diperlukan OAuth client jenis
"Desktop app" di Google Cloud Console. Proyek Firebase Anda otomatis juga merupakan proyek
Google Cloud.

1. Buka <https://console.cloud.google.com> dan pilih proyek yang sama (nama Nocturne).
2. Menu **APIs & Services → OAuth consent screen** (di tampilan baru: **Google Auth Platform**):
   - **Branding**: nama aplikasi `Nocturne`, isi email dukungan. Jangan upload logo (itu
     memicu verifikasi), dan biarkan kolom domain kosong. Peringatan "Your branding needs to
     be verified" boleh diabaikan: layar login Google menampilkan alamat proyek, bukan nama
     Nocturne, tetapi login tetap berfungsi.
   - **Audience**: pilih **External**, lalu klik **Publish app** agar statusnya
     **In production**. Kalau tombolnya tertulis **Back to testing**, berarti sudah In
     production. Kalau masih *Testing*, hanya akun yang didaftarkan sebagai test user yang
     bisa login Google. Nocturne hanya meminta email dan nama (openid, email, profile), jadi
     tidak perlu verifikasi Google dan batas "OAuth user cap" tidak berlaku.
   - Banner "Start your Free Trial" tidak perlu diklik (itu meminta kartu kredit).
3. **Clients** (atau **Credentials**) → **Create client**:
   - Application type: **Desktop app**
   - Name: `Nocturne Windows`
   - **Create**. Salin **Client ID** ke `googleDesktopClientId` dan **Client secret** ke
     `googleDesktopClientSecret`.
4. `googleWebClientId` adalah Client ID dari **Web client (auto created by Google Service)**
   di daftar **Clients**, sama dengan Web client ID di Firebase (langkah 2).

## 6. Isi firebase.properties

1. Di folder proyek, salin `firebase.properties.example` menjadi `firebase.properties`.
2. Isi kelima nilai dari langkah di atas.

File ini tidak ikut ter-commit ke GitHub (sudah ada di `.gitignore`). Web API Key dan client
ID memang ikut terpasang di dalam APK dan EXE. Itu normal untuk Firebase: yang melindungi
data adalah aturan database di langkah 3, bukan kerahasiaan kunci ini.

Jangan membatasi API key hanya untuk aplikasi Android. Versi Windows memakai kunci yang
sama. Kalau ingin membatasi, batasi per API: **Identity Toolkit API** dan **Token Service API**.

## Memantau pemakaian

- **Realtime Database → Usage**: penyimpanan, unduhan bulanan, dan koneksi bersamaan.
  Batas gratisnya 1 GB, 10 GB/bulan, dan 100 koneksi.
- **Authentication → Users**: daftar akun. Sebagai pemilik proyek, Anda bisa melihat email
  teman yang mendaftar, tetapi tidak bisa melihat password mereka.

## Cara kerja singkat

- Setiap perubahan dicatat beserta waktunya, juga saat offline, lalu dikirim saat tersambung.
- Lagu yang ditambahkan di perangkat mana pun selalu disimpan. Untuk nama, urutan, dan status
  dihapus, yang berlaku adalah perubahan yang terakhir.
- Saat pertama kali login, playlist dan lagu disukai yang sudah ada di perangkat digabung ke
  akun. Tidak ada yang hilang.
- Yang disimpan hanya keterangan lagu (judul, artis, sampul, ID), bukan file musiknya.
  Unduhan offline tetap per perangkat.

## Dashboard (opsional)

Halaman web untuk memantau akun, perangkat, versi Nocturne, playlist, dan lagu disukai.
Halaman ini hanya bisa dibuka oleh satu akun Google admin. Pengguna lain tetap hanya bisa
membaca datanya sendiri.

1. Di `firebase.properties`, isi `adminEmail` dengan akun Google admin.
2. Pasang Firebase CLI (sekali), lalu login:
   `npm install --prefix ..\.firebase-tools firebase-tools`, kemudian
   `..\.firebase-tools\node_modules\.bin\firebase.cmd login`.
3. Unggah dashboard beserta aturan database (aturan aplikasi ditambah akses baca admin):
   `powershell -ExecutionPolicy Bypass -File dashboard\deploy.ps1`
4. Buka `https://<project-id>.web.app` dan masuk dengan akun admin.

Skrip ini menimpa aturan di tab **Rules** dengan `firebase/database.rules.json` ditambah
akses admin. Kalau aturan diubah lewat konsol, jalankan skrip ini lagi agar tetap sama.
Nocturne mencatat profil dan perangkat (nama, platform, versi, terakhir aktif) paling sering
sekali per jam. Itulah yang ditampilkan di dashboard.

## Menguji dengan Firebase Emulator

Untuk memastikan aturan database dan sinkronisasi bekerja persis seperti di Firebase, tanpa
menyentuh proyek asli, jalankan:

`powershell -ExecutionPolicy Bypass -File firebase\test-emulator.ps1`

Skrip ini menyalakan emulator Authentication dan Realtime Database di laptop dengan aturan
dari `firebase/database.rules.json`, lalu menjalankan `EmulatorSyncTest`: sinkron dua
perangkat, pengguna tidak bisa membaca data orang lain, hanya admin terverifikasi yang bisa
membaca semua data, dan setelah akun dihapus tidak ada yang tersisa.

## Disarankan di konsol

- **Google Cloud → APIs & Services → Credentials → kunci API (Browser key):** batasi per
  API ke **Identity Toolkit API** dan **Token Service API**. Jangan pakai batasan Android
  atau situs, karena versi Windows memakai kunci yang sama.
- **Authentication → Settings → Password policy:** boleh dinaikkan, misalnya minimal 8
  karakter.
