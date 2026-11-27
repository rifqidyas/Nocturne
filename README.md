<p align="center">
  <img src="docs/logo.png" width="128" alt="Nocturne logo" />
</p>

<h1 align="center">Nocturne</h1>

<p align="center">
  Pemutar musik Android tanpa iklan. Katalog dari YouTube Music, lirik tersinkron dari LRCLib,
  dan playlist Spotify bisa diimpor lewat link.
</p>

<p align="center"><i>An ad-free Android music player. English summary below.</i></p>

---

## Fitur

- **Tanpa iklan, tanpa analitik.** Tidak ada SDK iklan atau pelacak.
- **Beranda dan pencarian** dari YouTube Music: lagu, video, album, artis, playlist, genre, dan mood. Hasil pencarian bisa di-scroll tanpa batas, dan riwayat pencarian tersimpan.
- **Pemutar lengkap**: cover berputar pelan, seek bar halus, acak dan ulang, antrean, serta putar otomatis lagu serupa. Geser ke bawah untuk menutup, geser ke atas dari mini player untuk membuka.
- **Lirik tersinkron** (LRCLib), bisa layar penuh. Ada **romanisasi** Korea, romaji Jepang (kamus offline Kuromoji), dan pinyin Mandarin tepat di bawah baris aslinya.
- **Kenali musik** dari suara di sekitar lewat mikrofon.
- **Koleksi**: Lagu yang Disukai, playlist buatan sendiri (tanpa login), riwayat pemutaran 2 hari, dan unduhan untuk diputar offline.
- **Impor playlist Spotify lewat link**. Setiap lagu dicocokkan secara ketat (judul, artis, durasi) ke YouTube Music, dan sumber audionya bisa dipilih manual kalau keliru.
- **Login akun YouTube Music** (opsional) untuk melihat playlist dan lagu yang disukai di akunmu.
- **Bahasa Indonesia dan Inggris**, tema terang dan gelap, plus **mode ringan** untuk HP spek rendah.
- Pemutaran di latar belakang dengan kontrol di notifikasi, layar kunci, dan headset.

## Unduh

Ambil file APK terbaru di halaman **[Releases](../../releases)**, lalu pasang di HP Android 8.0 ke atas.

> **Tentang Google Play Protect:** APK resmi Nocturne ditandatangani dengan kunci rilis yang sama
> di setiap versi. Karena aplikasi ini tidak dari Play Store, Play Protect bisa saja tetap
> menampilkan peringatan "aplikasi tidak dikenal" saat pertama kali dipasang. Pilih
> **Detail lainnya → Tetap instal**. Hanya pasang APK dari halaman Releases repo ini.

Kalau kamu pernah memasang versi lama bernama *Wave*, Nocturne akan terpasang sebagai aplikasi
terpisah karena memakai ID aplikasi dan kunci tanda tangan baru. Wave bisa dihapus setelahnya.
Data di Wave (lagu yang disukai, playlist, unduhan) tidak ikut pindah.

## Build dari source

Yang dibutuhkan: JDK 17 atau lebih baru (misalnya JBR bawaan Android Studio) dan Android SDK 36.

```bash
./gradlew assembleRelease      # Windows: gradlew.bat assembleRelease
```

Hasil build ada di `app/build/outputs/apk/release/`. Tanpa kunci rilis sendiri, APK otomatis
ditandatangani dengan kunci debug. APK itu bisa dipasang, tapi tidak bisa memperbarui APK resmi.

### Menandatangani dengan kunci sendiri

Buat file `keystore.properties` di root proyek. File ini sudah di-ignore oleh git, jadi jangan pernah di-commit:

```properties
storeFile=/path/ke/kunci-rilis.jks
storePassword=...
keyAlias=...
keyPassword=...
```

### Tes

```bash
./gradlew testDebugUnitTest
```

Beberapa tes memakai rekaman respons API di folder `test-fixtures/`, yang tidak ikut ke git.
Kalau folder itu tidak ada, tes tersebut otomatis dilewati.

## Teknologi

Kotlin, Jetpack Compose, Media3 (ExoPlayer), OkHttp, kotlinx.serialization, dan Coil.
Tidak memakai database atau framework DI, jadi aplikasinya tetap ringan.

## Terima kasih

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0), sumber audio
- [LRCLib](https://lrclib.net), lirik tersinkron
- [Kuromoji](https://github.com/atilika/kuromoji) (Apache-2.0), pembaca kanji untuk romaji
- [SongRec](https://github.com/marin-m/SongRec), referensi algoritma sidik jari audio untuk fitur Kenali musik

## Penafian

Nocturne adalah proyek pribadi dan tidak berafiliasi dengan YouTube, Google, Spotify, atau Shazam.
Semua merek dagang milik pemiliknya masing-masing. Gunakan sesuai ketentuan layanan yang berlaku
di tempatmu, dan dukung musisi favoritmu.

## Lisensi

[GNU General Public License v3.0](LICENSE). Nocturne memakai NewPipe Extractor yang berlisensi
GPL-3.0, jadi seluruh aplikasi juga dirilis dengan lisensi yang sama.

---

## English

**Nocturne** is an ad-free Android music player (Android 8.0+). The catalog and audio come from
YouTube Music (via NewPipe Extractor), synced lyrics come from LRCLib (with Korean, Japanese and
Chinese romanization), and Spotify playlists can be imported by link with strict track matching.
It also has song recognition, offline downloads, local playlists without an account, optional
YouTube Music sign-in, English and Indonesian UI, light and dark themes, and a lite mode for
low-end phones.

Download the APK from **[Releases](../../releases)**. To build it yourself, run
`./gradlew assembleRelease`. Licensed under GPL-3.0.
