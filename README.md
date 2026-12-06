# d2browser

Browser Android mini berbasi WebView (Kotlin murni, satu file `MainActivity.kt`) yang punya satu kemampuan tidak biasa: **bisa dikendalikan dari jauh oleh AI assistant (Muse) atau dari CLI** lewat sebuah relay kecil di Cloudflare Worker.

Kenapa browser ini dibuat? Karena pendaftaran akun di banyak situs (contoh: Railway) memakai Turnstile/Cloudflare Check yang selalu menolak browser otomatis di server, tapi **lolos mulus dari browser di HP asli pemiliknya**. Dengan d2browser + relay, AI bisa "menyetir" browser di HP kamu — membuka halaman, menekan tombol, mengisi form, membaca isi halaman — sementara situs yang dibuka melihat perangkat dan IP asli kamu, bukan bot.

> ⚠️ **Catatan versi publik:** alamat relay bawaan di source code ini sudah diganti placeholder. Kunci relay asli pemilik TIDAK ikut dipublikasikan. Kalau kamu mau pakai sendiri, kamu wajib deploy relay kamu sendiri dan mengisi alamat relay kamu (lihat bagian **Pasang Relay**). Jangan pernah mempublikasikan alamat relay lengkap milikmu — alamat itu sekaligus kuncinya.

---

## Daftar Isi

- [Fitur Browser](#fitur-browser)
- [Fitur Remote](#fitur-remote)
- [Cara Kerja Remote (Arsitektur)](#cara-kerja-remote-arsitektur)
- [Isi Repo](#isi-repo)
- [Pasang Relay](#pasang-relay)
  - [Opsi A — Cloudflare Worker + D1 (disarankan)](#opsi-a--cloudflare-worker--d1-disarankan)
  - [Opsi B — Node.js di VPS](#opsi-b--nodejs-di-vps)
- [Build APK](#build-apk)
- [Menghubungkan App ke Relay](#menghubungkan-app-ke-relay)
- [Mengendalikan dari CLI](#mengendalikan-dari-cli)
- [Mengendalikan dari Muse Lain](#mengendalikan-dari-claude-lain)
- [Daftar Perintah Remote](#daftar-perintah-remote)
- [Keamanan](#keamanan)
- [Keterbatasan](#keterbatasan)
- [Lisensi](#lisensi)

---

## Fitur Browser

- **Multi-tab tanpa batas jumlah** dengan chip tab bergaya Chrome. Supaya RAM tetap aman, yang benar-benar dimuat di memori dibatasi 5 tab terakhir dipakai (di luar tab yang di-pin Selalu Hidup) - tab lain tetap ada sebagai catatan ringan dan dimuat lagi saat dibuka, persis cara Chrome membuang tab lama, tombol hitung tab berbentuk kotak, dan **grid tab** berisi thumbnail tiap tab.
- **Tab persisten** — semua tab (URL, mode desktop per tab, status keep-alive) tersimpan dan dipulihkan saat app dibuka lagi.
- **Lazy loading tab** — saat app start, hanya tab terakhir yang dipakai dan tab keep-alive yang dimuat; tab lain baru dimuat saat pertama kali dibuka (hemat RAM & kuota).
- **📌 Selalu Hidup (keep-alive) per tab** — tekan lama chip tab atau kartu grid untuk mengunci tab agar WebView-nya tidak di-pause di background.
- **Mode Desktop per tab** (seperti Chrome Android) — bukan global. Ada *watchdog* MutationObserver yang menjaga meta viewport tetap `width=980` karena sebagian situs (mis. dashboard Railway) mengembalikan viewport ke lebar HP saat boot, yang sebelumnya merusak mode desktop.
- **Tema terang/gelap** yang benar-benar diterapkan ke halaman web (app di-`recreate()` saat ganti tema supaya situs yang mengikuti skema warna sistem ikut berubah).
- **Pull-to-refresh** yang memeriksa scroller terdalam di bawah jari lewat `elementFromPoint` — halaman dashboard modern scroll di dalam `div`, jadi cek `scrollY` bawaan WebView tidak cukup.
- **DevTools Eruda** + dialog konsol JS, dan dukungan **UserScript** sederhana.
- Link `target=_blank`/popup dibuka sebagai **tab baru** sungguhan.
- URL bar melebar penuh saat fokus (mode edit).
- User-Agent bermerek `d2browser` (mobile & desktop). Catatan jujur: header `Sec-CH-UA` dan `X-Requested-With` dicap oleh engine Chromium/WebView dan **tidak bisa diubah dari kode app**.
- Bisa dijadikan **browser default** Android, mendukung fullscreen.

## Fitur Remote

- Mode **Remote Muse** ON/OFF dari menu ⋮ (tersimpan, otomatis jalan lagi saat app dibuka bila sebelumnya ON).
- **Alamat server relay bisa diganti** dari menu ⋮ → "Ganti Server Remote…" (tersimpan sebagai preferensi, mengalahkan alamat bawaan). Ada tombol Reset untuk kembali ke bawaan.
- Polling perintah tiap ±2 detik di thread background.
- Perintah yang berumur lebih dari 120 detik diabaikan; ID perintah yang sudah dieksekusi diingat (dedupe, maks 200) supaya tidak dobel.
- Hasil teks halaman dikirim terpotong-potong (chunk 3000 karakter, maks ±12.000) lalu digabung lagi di sisi pengendali.

## Cara Kerja Remote (Arsitektur)

Pola yang dipakai adalah **kotak surat (mailbox)**:

```
 Pengendali (Claude/CLI)          Relay (Worker/VPS)              HP kamu (d2browser)
        |                               |                               |
        |  POST /wm/<kunci>/cmd         |                               |
        |  "CMD <id> open https://…"    |                               |
        |------------------------------>|  (perintah disimpan)          |
        |                               |<--------- GET /cmd -----------|  app mengecek
        |                               |---------- perintah ---------->|  tiap ±2 detik
        |                               |                               |  app menjalankan:
        |                               |                               |  buka URL / klik / isi
        |                               |<--------- POST /res ----------|  app menitipkan hasil
        |  GET /wm/<kunci>/res          |                               |
        |<------------------------------|  (hasil dibaca & dihapus)     |
```

Kenapa tidak koneksi langsung? Karena HP di belakang NAT dan AI berjalan di server lain — kotak surat HTTP biasa adalah cara paling sederhana dan paling tahan banting: tidak ada WebSocket, tidak ada port terbuka di HP, dan relay-nya bisa pindah-pindah (VPS → Cloudflare Worker) tanpa mengubah protokol.

Dua implementasi relay disediakan dan **protokolnya identik**:

| | Cloudflare Worker + D1 | Node.js di VPS |
|---|---|---|
| File | `relay-worker.js` | `relay-server.js` |
| Penyimpanan antrean | Database D1 (tabel `mb`) | Memori proses |
| Biaya | Gratis (kuota free D1 lega untuk polling 2 detik) | Butuh VPS + port terbuka |
| Ketahanan | Jalan terus, tidak tergantung VPS | Mati kalau VPS mati |
| Catatan | Durable Objects tidak dipakai; D1 dipilih karena konsisten kuat dan murah dibaca | Simpan kunci di env `WM_SECRET` |

### Multi-User & Pendaftaran Mandiri (relay-worker.js versi terbaru)

`relay-worker.js` di repo ini adalah relay **multi-user**:

- Halaman utama Worker (`/`) adalah **halaman pendaftaran**: pengunjung mengisi nama, Worker membuatkan kunci acak, menyimpannya di tabel `users` (D1), lalu menampilkan halaman hasil berisi **alamat relay pribadi** (siap salin) dan **teks perintah lengkap untuk Muse** (siap salin, alamat sudah terisi).
- Kotak surat tiap user terpisah berdasarkan kuncinya: `/wm/<kunci>/cmd|res`. Kunci yang tidak terdaftar ditolak `404`.
- Konstanta `OWNER_KEY` adalah kunci pemilik server yang selalu valid tanpa daftar — dipakai agar alamat relay lama pemilik tetap jalan. Ganti placeholder-nya dengan kunci kamu sendiri, atau biarkan saja (pendaftaran tetap berfungsi).
- Pemilik server bisa mencabut akses user mana pun dengan menghapus baris kuncinya dari tabel `users`.
- Di aplikasi, alamat relay bawaan sekarang **kosong**. Pengguna baru memakai menu **⋮ → 🔑 Buat Kunci Relay (daftar)** untuk membuka halaman pendaftaran Worker ini langsung dari dalam app, lalu menempel alamat pribadinya di **⋮ → Ganti Server Remote…**.

Catatan kuota: Worker gratis dibatasi ±100 ribu request/hari dan tiap HP yang mode Remote-nya ON memeriksa kotak surat tiap ±2 detik (±43 ribu/hari), jadi satu Worker gratis realistis untuk 2–3 pengguna aktif. Untuk komunitas lebih besar, tiap pengguna deploy Worker sendiri dari file ini.

## Isi Repo

```
d2browser/
├── src/MainActivity.kt       # SELURUH app (browser + remote) dalam satu file Kotlin
├── AndroidManifest.xml
├── res/                      # strings + ikon launcher
├── assets/eruda.js           # DevTools Eruda (library pihak ketiga)
├── build.sh                  # pipeline build manual tanpa Gradle
├── relay-worker.js           # relay Cloudflare Worker + D1 (template, ganti kuncinya)
├── relay-server.js           # relay alternatif: Node.js untuk VPS (kunci dari env)
├── remote.py                 # driver CLI (Python) untuk mengendalikan dari komputer
├── remote.sh                 # driver CLI (bash/curl) untuk Termux/terminal
├── panduan-claude-lain.txt   # teks siap tempel agar Muse lain bisa ikut menyetir
└── icon-d2b-512.png          # ikon master 512px
```

## Pasang Relay

### Opsi A — Cloudflare Worker + D1 (disarankan)

1. Buat database D1 bernama persis `d2browser-mailbox` (dashboard Cloudflare → Storage & Databases → D1, atau lewat tool favoritmu).
2. Buat Worker baru, misalnya bernama `d2browser-relay`.
3. Salin isi `relay-worker.js` ke Worker tersebut, lalu **ganti `__WM_SECRET__`** dengan kunci acak panjang buatanmu sendiri (mis. 48 karakter hex). Kunci ini yang nanti menjadi bagian `/wm/<kunci>` pada alamat relay.
4. Di pengaturan Worker → Bindings, tambahkan binding D1:
   - Type: D1 database
   - Variable name: persis `MAILBOX_DB`
   - Database: `d2browser-mailbox`
5. Deploy, dan aktifkan subdomain `workers.dev` untuk Worker itu.
6. Alamat relay final kamu berbentuk:
   `https://d2browser-relay.<subdomain-kamu>.workers.dev/wm/<kunci-kamu>`
7. Tes dari terminal:
   ```bash
   BASE="https://d2browser-relay.<subdomain-kamu>.workers.dev/wm/<kunci-kamu>"
   curl -X POST "$BASE/cmd" -d 'CMD 1 info'
   curl "$BASE/cmd"        # harus mengembalikan perintah yang barusan dikirim
   curl -X POST "$BASE/res" -d 'OK 1 tes'
   curl "$BASE/res"        # -> ["OK 1 tes"]
   curl "$BASE/res"        # -> [] (membaca = mengosongkan)
   curl "https://d2browser-relay.<subdomain-kamu>.workers.dev/wm/salah/res"   # -> 404
   ```
   Tabel D1 dibuat otomatis oleh Worker saat request pertama (`CREATE TABLE IF NOT EXISTS`).

### Opsi B — Node.js di VPS

1. Salin `relay-server.js` ke VPS.
2. Jalankan dengan kunci dari environment:
   ```bash
   WM_SECRET=<kunci-acak-panjang> WM_PORT=8080 node relay-server.js
   ```
   (disarankan dibungkus systemd supaya hidup lagi setelah reboot).
3. Pastikan port-nya bisa dijangkau dari internet (cek security group/firewall).
4. Alamat relay: `http://<ip-vps>:8080/wm/<kunci-kamu>`.

## Build APK

Repo ini sengaja **tanpa Gradle** — build memakai pipeline manual `aapt2 → kotlinc → d8 → zipalign → apksigner` yang didokumentasikan di `build.sh`. Cara ini lahir dari pengalaman: Gradle daemon tidak bisa jalan di semua lingkungan, sementara pipeline manual selalu bisa.

Syarat: JDK 17, Kotlin compiler, Android SDK platform 34 + build-tools 34.0.0, dan keystore milikmu sendiri.

```bash
# 1) buat keystore sekali saja (contoh)
keytool -genkeypair -keystore webmini.keystore -alias webmini \
  -keyalg RSA -keysize 2048 -validity 10000

# 2) sesuaikan path toolchain + keystore di build.sh
# 3) jalankan
./build.sh
```

Hal-hal yang gampang salah (sudah terbukti di proyek ini):

- `classes.dex` harus berada di **root** file APK, bukan di dalam folder `dex/`.
- Saat `aapt2 link`, file `res-compiled.zip` wajib jadi **input posisional**, bukan cuma di-`-I`.
- Folder output `d8` harus **sudah ada** sebelum d8 jalan.
- Jalankan `aapt2 compile --dir res` ulang setiap kali ada perubahan di folder `res/`.
- Package name di proyek ini `com.dfathu.webmini` (nama app-nya "d2browser"). Package sengaja tidak diganti saat rebrand supaya update bisa ditimpa tanpa kehilangan tab & pengaturan. Ganti package di `AndroidManifest.xml` kalau kamu fork — tapi ingat, beda package = app baru, data lama tidak ikut.

## Menghubungkan App ke Relay

1. Buka `src/MainActivity.kt`, cari konstanta `defaultRelay`, isi dengan alamat relay lengkap milikmu.
2. Build ulang dan install APK-nya.
   - Alternatif tanpa build ulang: di app, menu ⋮ → **"Ganti Server Remote…"** → tempel alamat relay kamu → Simpan. Cara ini cocok untuk mencoba-coba.
3. Nyalakan mode remote: menu ⋮ → **"Remote Muse: ON"**.
4. Cek alamat yang sedang aktif kapan saja lewat menu ⋮ → **"Status Remote"** — di situlah alamat lengkap (beserta kunci) ditampilkan; dari situ kamu bisa menyalinnya untuk dibagikan ke pengendali lain.

## Mengendalikan dari CLI

### Dari komputer (Python)

`remote.py` membaca alamat relay dari file `remote-relay-worker.txt` (atau `remote-relay.txt`) di folder yang sama, formatnya satu baris: `base=<alamat-relay-lengkap>`.

```bash
python3 remote.py info
python3 remote.py "open https://example.com"
python3 remote.py "opennew https://example.com"
python3 remote.py text
python3 remote.py "tap Masuk"
python3 remote.py "input 0 kata-kunci"
python3 remote.py enter
```

Catatan transport: dari sebagian jaringan, request Python (`urllib`) ke `workers.dev` ditolak Cloudflare (403 / koneksi diputus) karena User-Agent dan sidik jari TLS-nya. `remote.py` di repo ini sudah menanganinya dengan mengirim request Worker lewat `curl` ber-User-Agent browser. Relay VPS tetap memakai jalur langsung.

### Dari Termux / terminal mana pun (bash + curl)

Isi variabel `RELAY=` di `remote.sh` dengan alamat relay kamu, lalu:

```bash
chmod +x remote.sh
./remote.sh info
./remote.sh open https://example.com
./remote.sh text
./remote.sh tap Masuk
```

## Mengendalikan dari Muse Lain

File `panduan-claude-lain.txt` berisi teks petunjuk lengkap yang tinggal ditempel ke Muse (atau AI agent lain yang bisa menjalankan HTTP request): protokol kotak surat, daftar perintah, dan aturan mainnya. Kamu tetap harus memberikan **alamat relay lengkap** secara terpisah, karena alamat itu tidak ditulis di file panduan.

## Daftar Perintah Remote

| Perintah | Fungsi |
|---|---|
| `open <url>` | Buka URL di tab aktif |
| `opennew <url>` | Buka URL di tab baru |
| `text` | Ambil teks halaman aktif (maks ±12.000 karakter, dikirim per potongan) |
| `info` | Info tab aktif + daftar semua tab (nomor, judul, URL) |
| `taplist` | Daftar teks elemen yang bisa diklik (maks 50) |
| `tap <teks>` | Klik elemen yang teksnya mengandung `<teks>` |
| `input <n> <nilai>` | Isi kolom input ke-`<n>` yang terlihat (mulai dari 0) |
| `enter` | Tekan Enter / submit form |
| `back` | Kembali ke halaman sebelumnya |
| `reload` | Muat ulang halaman |
| `switch <n>` | Pindah ke tab nomor `<n>` (sesuai daftar dari `info`) |

Format kawatnya sederhana: pengendali POST body `CMD <id> <perintah>` ke `<alamat>/cmd`; app mengambilnya, menjalankan, dan POST hasil `OK <id> …` / `ERR <id> …` (atau potongan `RES <id> <bagian>/<total> …` untuk teks panjang) ke `<alamat>/res`; pengendali membaca hasil dengan GET `<alamat>/res` (sekali baca langsung kosong).

Contoh nyata alur pendaftaran akun yang lolos Turnstile (yang melahirkan proyek ini): pengendali membuka halaman login dari HP pemilik → menekan "Log in using email" → mengisi email → menekan Continue (kadang perlu ditekan dua kali: tunggu token Turnstile siap) → membaca kode verifikasi dari inbox email pemilik → mengisikannya → menekan Verify → sampai di dashboard. Semua dari HP pemilik, jadi tidak ada tantangan bot sama sekali.

## Keamanan

- **Alamat relay lengkap = kunci.** Siapa pun yang memegangnya bisa menyetir browser kamu selama mode Remote ON. Perlakukan seperti password: jangan diposting, jangan dimasukkan ke repo publik, jangan dibagikan ke orang/agent yang tidak kamu percaya.
- Mode Remote bisa **dimatikan kapan saja** dari app (menu ⋮ → "Remote Muse: OFF"). App tertutup = tidak ada yang bisa menyetir.
- **Password tidak pernah lewat remote.** Aturan main proyek ini: kata sandi selalu diketik sendiri oleh pemilik di HP-nya. Pengendali hanya menyetir hal-hal lain.
- CAPTCHA berbentuk puzzle juga diselesaikan pemilik sendiri dengan tap di HP.
- Kalau kunci bocor: ganti `WM_SECRET` di Worker (redeploy) / env di server VPS, lalu perbarui alamat di app (build ulang atau lewat menu "Ganti Server Remote…"). Selesai — alamat lama langsung mati.
- Relay memeriksa kunci di path; kunci salah = `404`, tanpa pesan lain.

## Keterbatasan

- Ini browser WebView, bukan Chrome penuh: sebagian situs dengan deteksi WebView ketat bisa tampil berbeda; header `Sec-CH-UA`/`X-Requested-With` tidak bisa disamarkan dari kode app.
- Pengendali hanya bisa berinteraksi lewat perintah di atas (klik berbasis teks, isi input berdasarkan urutan) — tidak ada screenshot/koordinat piksel.
- Polling ±2 detik berarti ada jeda alami beberapa detik per perintah; teks halaman dibatasi ±12.000 karakter per pengambilan.
- Android tetap bisa membunuh app di background pada tekanan RAM ekstrem; fitur keep-alive hanya melindungi per tab selama app hidup.

## Lisensi

Proyek eksperimen pribadi — silakan dipakai, dimodifikasi, dan di-fork untuk keperluanmu sendiri. Eruda (`assets/eruda.js`) adalah library pihak ketiga dengan lisensinya sendiri.
