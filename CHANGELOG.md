# Changelog — Sodium-Android

All notable changes to this project are documented here. The format is
inspired by [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Unduhan di dalam app — narik langsung dari link (2026-12-06)

- **Unduhan layanan tidak lagi lewat DownloadManager / folder
  Unduhan sistem.** Kalau layanan (WhatsApp Web, Instagram, Gmail,
  …) memicu unduhan, Sodium kini menarik file-nya langsung dari
  link itu sendiri: request GET dengan User-Agent desktop dan cookie
  sesi WebView + referer, jadi unduhan yang butuh login tidak lagi
  gagal 403 / jadi halaman login. File di-stream (buffer 8 KB, tidak
  pernah dimuat utuh ke memori) ke cache aplikasi
  (`cacheDir/downloads/`), dengan progress di panel Unduhan dan
  tombol Batalkan (file setengah jalan dihapus).
- **File itu SEMENTARA, bukan penyimpanan permanen.** File dihapus
  otomatis setelah dibuka/dibagikan (saat app dibuka lagi — tidak
  pernah saat viewer eksternal masih membacanya) atau setelah **12
  jam** (koreksi pengguna 2026-12-06 08:38 WIB: sebelumnya 24 jam di
  draf, diubah ke 12 jam). Pembersihan juga jalan tiap app dibuka:
  file yang sudah tidak ada record-nya ikut dihapus. Catatan yang
  jujur: sistem Android juga bisa membersihkan cache bila storage
  menipis — record-nya tetap tersimpan, jadi file bisa diunduh lagi.
- **Siklus yang dimaksud: unduh → pakai → terhapus otomatis →
  unduh lagi bila perlu**, supaya storage tidak pernah penuh.
  Record unduhan (URL + nama + MIME) selalu disimpan; cookie TIDAK
  disimpan jangka panjang — saat "Unduh lagi" ditekan, cookie dibaca
  ulang dari WebView saat itu juga.
- **Panel Unduhan** menampilkan total cache yang dipakai, tombol
  "Hapus semua", dan per file: Buka / Bagikan (langsung dari file
  cache via FileProvider — tanpa salinan), "Simpan ke Unduhan" (satu-
  satunya cara file jadi permanen di folder Unduhan sistem, hanya
  bila pengguna mengetuknya), Hapus, Batalkan saat mengunduh, dan
  "Unduh lagi" untuk file yang gagal / dibatalkan / sudah dihapus.
  Tidak ada lagi tombol "Buka folder unduhan". Badge di topbar
  menunjukkan unduhan aktif + yang selesai dan belum dilihat.
- **Pengaturan baru:** "Hapus unduhan otomatis setelah dibuka"
  (Pengaturan → Data & Tentang, default ON) — matikan bila ingin
  file tetap tersimpan.
- **Batas yang jujur:** nama file dibersihkan (tanpa `..` / path
  traversal, maks 100 karakter, tidak pernah menimpa file lama —
  jadi `file (2).pdf`); redirect hanya diikuti ke host https yang
  sama / subdomain-nya; unduhan APK update tetap memakai
  DownloadManager (AppUpdater) — hanya unduhan layanan yang
  berubah.

### Auto-update di dalam app (2026-12-06) — tanpa uninstall / install ulang

- **Cek update sungguhan:** tombol "Cek update" di topbar dan di
  Pengaturan → Data & Tentang kini memanggil GitHub Releases API
  (termasuk prerelease — v0.1.0 dulu rilis sebagai prerelease),
  bukan lagi sekadar membuka halaman rilis di browser. Halaman
  rilis tetap ada sebagai fallback.
- **Perbandingan versi semver yang benar:** `0.10.0` > `0.2.0`,
  prerelease < rilis yang sama, prefix `v` diabaikan.
- **Unduh & pasang:** unduhan memakai DownloadManager (tampil
  progres + notifikasi, bisa dibatalkan), lalu file diverifikasi
  sebelum dipasang — ukuran harus cocok dengan asset di API dan
  nama paket APK harus `id.sodium.android`. Pemasangan dibuka
  lewat FileProvider + installer sistem; **tidak pernah diam-diam**,
  Android selalu meminta konfirmasi Anda di layar installer.
  Update menimpa aplikasi yang ada — **tanpa uninstall, tanpa
  hapus data** — jadi login dan layanan tetap aman.
- **Otomatis (default ON):** diperiksa max 1x sehari saat app
  dibuka, hanya memberi tahu (dialog + titik merah di topbar) bila
  ada update — tidak pernah memaksa, tidak pernah mengunduh
  sendiri. Bisa dimatikan di Pengaturan → Data & Tentang.
- **Izin instal:** bila izin "Instal aplikasi tak dikenal" belum
  diberikan, app menjelaskan dan membuka halaman pengaturannya;
  tanpa izin itu update tidak bisa dipasang.
- **Batas yang jujur:** GitHub API tanpa login dibatasi 60
  request/jam/IP — bila kena rate limit, app menampilkan "coba
  lagi nanti" dan tidak mengulang-ulang sendiri. Rilis tanpa asset
  APK dilaporkan apa adanya. Update Play Store (AppUpdateManager)
  belum berlaku — baru bisa dipakai bila app sudah ada di Play
  Store.

### AI Agent (2026-12-06) — port desktop `PLAN-AI-AGENT.md` / `agent.rs`

- **Panel agent di dalam app** (tombol petir di topbar, sebelumnya
  hilang dari batch parity): chat Obsidian Na, riwayat tersimpan
  lokal, status Berpikir / Mengeksekusi [tool] / Menunggu
  konfirmasi, kartu konfirmasi Ya–Batalkan, screenshot tampil
  sebagai thumbnail di chat, tombol Hentikan, Bersihkan riwayat.
- **LLM milik pengguna:** API key + base URL + model diatur di
  Pengaturan → Agent (OpenAI-compatible `/chat/completions`,
  `max_tokens: 2048`, loop tool max 10 langkah, 6 pesan riwayat
  terakhir — sama seperti desktop). Daftar model dimuat dari
  `GET {base}/models` (difilter: tanpa embedding/whisper). Kunci
  disimpan **terenkripsi AndroidKeyStore AES-256-GCM**, tidak
  pernah plaintext. Tanpa key, panel menampilkan state setup —
  bukan chat palsu. Tidak ada key yang di-hardcode.
- **Tool yang jalan (hanya di layanan aktif):**
  `get_current_url`, `scrape_text`, `scrape_structured`
  (Shopee/Tokopedia Seller), `navigate` (domain check
  exact-or-dot-suffix — menutup lubang suffix desktop),
  `wait_for_element`, `click`, `type_text`, `capture_screenshot`
  (PNG app-private + thumbnail), `print_page` (PrintManager),
  `write_file` (hanya `agent-files/`, konfirmasi + tanpa
  overwrite diam-diam), `read_csv` (termasuk **semicolon**,
  standar Excel Indonesia), `remember` / `forget_memory`
  (konfirmasi + provenance sumber/waktu, daftar + hapus di
  Pengaturan → Agent). Setiap pemanggilan tool dicatat di chat.
- **Memori:** JSON + index keyword (tanpa SQLite/FTS5 dan tanpa
  embedding/ONNX di batch ini — dikatakan jujur di
  `docs/agent-android.md`).
- **Telegram (opsional):** bot token dienkripsi, polling di
  foreground service (long-poll 20 dtk). Satu chat pemilik yang
  terikat saat `/start` pertama; chat lain diabaikan. **Perintah
  tidak pernah dieksekusi saat app terkunci PIN** (bug desktop
  yang diperbaiki di sini, bukan diulang). Konfirmasi dua jalur
  (panel atau YA/TIDAK di Telegram), kedaluwarsa 60 detik.
  Setelah reboot, buka app sekali untuk melanjutkan polling
  (tidak ada boot receiver).
- **Tidak ada di Android:** polling pesanan otomatis 10 menit,
  `read_sheet` (butuh Google Sheets auth), `list_skills` /
  `read_skill` (tidak ada skill store di perangkat). Lihat
  `docs/agent-android.md` untuk tabel lengkap + alasannya.
- **Keamanan:** tool tidak jalan saat PIN terkunci; `write_file`
  dan `remember`/`forget_memory` selalu konfirmasi; tidak ada
  emoji di UI app (boleh di pesan Telegram); PIN tetap tanpa
  pemulihan kalau lupa.

### Adblock YouTube (2026-12-06) — port `adblock/youtube.js` desktop

- Script desktop v1.1.0 di-port **verbatim** (SHA-256
  `9af071a83286acdb9dcefa929f7fa6d846a917b2b4a13bd81cd8c568df35cb94`):
  CSS hide + iklan in-stream diputar mute 16x + klik Skip.
- Injeksi di `WebViewClient.onPageFinished` (script bundel v1.1.0;
  script unduhan menimpa bila lebih baru), re-injeksi saat toggle
  berubah.
- Aturan efektif: **global ON (Pengaturan → Adblock) DAN
  per-service opt-in (default off) DAN URL YouTube.** Hanya di
  layanan YouTube; layanan lain tidak tersentuh.
- Update script: `adblock/manifest.json` dari repo ini; unduh
  hanya bila versi lebih baru.
- **Best-effort, jujur:** YouTube sering mengubah DOM iklannya,
  jadi tidak semua iklan terblokir. Tidak mengklaim memblokir
  semua iklan, tidak mengganggu login/playback layanan lain.

### Perbaikan blocker dari tes HP pengguna (2026-12-06, itel P661N, navigasi 3 tombol)

- **Bottom bar tidak lagi tertutup tombol navigasi sistem.**
  Penyebabnya: `enableEdgeToEdge()` membuat window menggambar di
  belakang system bar, sementara bottom bar / rail / topbar tidak
  memakai inset sama sekali — tile bawah (WhatsApp, Telegram,
  Instagram, Messenger, X, gear) terpotong setengah dan tidak bisa
  diketuk. Perbaikan: topbar memakai `statusBarsPadding()`,
  bottom bar HP memakai `navigationBarsPadding()` (di dalam
  background chrome supaya strip inset tetap berwarna chrome),
  rail tablet memakai keduanya, dan layar PIN lock juga. Di
  navigasi gesture, inset-nya 0/kecil sehingga tampilan tidak
  berubah; di navigasi 3 tombol, bar terangkat penuh di atas
  tombol sistem. Ini release blocker — jangan rilis tanpa
  verifikasi di HP 3 tombol.
- **Fresh install mulai KOSONG — tidak ada layanan bawaan.**
  Lima layanan v0.1.0 (WhatsApp/Telegram/Instagram/Messenger/X)
  dulu di-seed otomatis tanpa dipilih pengguna, dan parity
  mempertahankannya. Sekarang: install baru menampilkan Welcome
  dan daftar kosong; pengguna menambah sendiri lewat picker
  (31 katalog + custom URL, ada pencarian dan tombol "Lewati").
  Flag DataStore baru `onboarding_completed`, diset hanya saat
  pengguna menambah layanan pertama, mengetuk "Lewati", atau
  menghapus semua layanan. Migrasi: pengguna v0.1.0 yang sudah
  pernah memakai app (terdeteksi dari kunci DataStore lama:
  `enabled_service_ids`, `last_service_id`, atau
  `notification_permission_asked`) tetap menyimpan 5 layanannya;
  install yang belum pernah dibuka tidak punya kunci itu dan
  mulai kosong. Pengguna lama yang mau kosong bisa memakai
  **"Hapus semua layanan"** baru di Pengaturan → Layanan
  (konfirmasi dua langkah; ikut menghapus semua cookie sehingga
  semua akun benar-benar keluar, karena WebView Android berbagi
  satu cookie store).

### Parity — tampilan & fitur Sodium desktop (v0.2.0)

- **Tampilan = Obsidian Na, bukan Material 3 biru.** Token warna
  diambil dari Sodium desktop (`ui/style.css`): dasar `#0E0F12`,
  chrome `#15171C`, panel `#17191F`, raised `#1F2127`, aksen kuning
  `#F5C518`, badge merah `#E5484D`. Tidak ada light mode dan tidak ada
  primary biru lagi — v0.1.0 memakai logika Mamah sendiri
  (`#1B6EF3`), yang dikoreksi pengguna 2026-12-06.
- **Navigasi Sodium:** HP = bottom bar 64px, tablet (lebar ≥ 600dp) =
  rail kiri 76px vertikal seperti desktop. Ikon layanan 48px radius
  14 di tile warna brand dengan inisial; layanan aktif ditandai pil
  kuning 4×24 di tepi; badge merah 17px di kanan atas (cap 999,
  animasi pop saat naik); pin = titik kuning kiri atas; layanan
  nonaktif redup 0.4; tombol `+` 44px border dashed; gear settings di
  ujung rail/bar.
- **Topbar 44px** (chrome, border bawah): reload layanan aktif, nama
  layanan aktif, kontrol zoom (− 100% +), Mode Senyap, Inbox, Unduhan,
  Cek update, dan nomor versi. Semua tombol berfungsi nyata.
- **Welcome screen** seperti desktop (tile Na kuning, "Sodium",
  tagline, 3 kartu fitur dengan teks yang sama).
- **Behaviour change:** app tidak lagi otomatis membuka WhatsApp saat
  pertama dibuka. Layanan terakhir dipakai dipulihkan hanya setelah
  pengguna pernah memilih satu; kalau belum, tampil Welcome.
- **Tambah layanan:** picker berisi katalog desktop (31 layanan,
  nama/URL/warna disalin dari `ui/main.js` CATALOG) + custom URL
  (nama + `https://…`). Satu layanan bisa ditambah berkali-kali
  (multi-akun, id `x-2`, nama `WhatsApp 2`), masing-masing dengan
  WebView/sesi sendiri. Daftar layanan tersimpan di DataStore.
- **Kelola layanan:** daftar dengan ikon/nama/URL, aktif/nonaktif,
  pin, duplikat, edit nama/URL (URL berubah = sesi WebView lama
  dibuang), hapus dua langkah, urutkan naik/turun. **Layanan yang
  dipin tidak pernah di-evict** saat memori tertekan (aturan desktop).
- **Zoom per layanan:** kontrol topbar mengikuti langkah desktop
  (50–200%), tersimpan per layanan, reset ke 100% dari label.
  Diimplementasikan via `WebSettings.textZoom` (zoom teks halaman).
- **Mode Senyap:** 30 menit / 1 jam / 2 jam / sampai dimatikan;
  selama aktif, notifikasi OS tidak dikirim (tombol mute menyala
  kuning). Status ditampilkan di Settings.
- **Inbox:** drawer berisi peristiwa unread dari semua layanan
  (ikon, judul, jumlah, jam); ketuk untuk membuka layanan itu
  (otomatis ditandai dibaca); tombol "Tandai dibaca".
- **Unduhan:** `WebView.setDownloadListener` menyerahkan file ke
  Android DownloadManager (jalur unduhan resmi sistem); Sodium hanya
  mencatat nama/URL/waktu untuk panel Unduhan, yang bisa membuka
  folder unduhan sistem.
- **Kunci PIN (Keamanan):** opsional, minimal 4 angka, disimpan
  sebagai hash SHA-256 + salt (bukan plaintext). Saat PIN aktif, app
  meminta PIN saat cold start sebelum menampilkan layanan. Tanpa PIN,
  perilaku lama tidak berubah.
- **Tampilan:** tampilkan nama layanan di bawah ikon (default mati,
  seperti desktop), ukuran ikon 48px/36px.
- **Data & Tentang:** versi dari `BuildConfig` (0.2.0), tautan kode
  sumber, "Cek update" membuka halaman releases GitHub di browser
  (bukan cek update palsu di dalam app).
- **Yang belum ada (jujur):** split view, AI Agent, Adblock, dan
  mode notifikasi per layanan (hanya global + Mode Senyap untuk
  sekarang). Penilaian kelayakan mobile ada di PR.
- Migrasi: pengguna v0.1.0 yang sudah pernah memakai app
  menyimpan 5 layanannya (terdeteksi dari kunci DataStore lama);
  install baru mulai kosong, lihat bagian blocker di atas.

### Fase 0 — Fondasi (v0.2.0)

- Version bump: `versionCode` 1 → 2, `versionName` 0.1.0 → 0.2.0
  (`app/build.gradle.kts` is the single source of truth; the Settings
  "About" row now reads `BuildConfig.VERSION_NAME` instead of a hardcoded
  string).
- CI now also runs `lintDebug` on every PR (`android.yml`); the lint
  report is uploaded as an artifact on every run.
- Fixed 4 pre-existing lint errors in `UnreadNotifier` (surfaced by the
  new lint step): `createChannel()` is now guarded to API 26+ (it would
  have crashed on API 24–25), and `notify()` now catches
  `SecurityException` if the notification permission is revoked
  mid-flight instead of crashing.
- Baseline v0.1.0 recorded in `docs/baseline-v0.1.0.md`.

### Fase 1 — Lazy WebView + lifecycle (v0.2.0)

- Cold start now creates only **one** WebView — the last-used service
  (from DataStore), or WhatsApp when there is no history. The other
  services' WebViews are created lazily the first time each service is
  selected, and are then kept alive (lazy means delayed creation, not
  destroy-on-switch), so login sessions survive switching.
- The active WebView is resumed (`onResume()` + `resumeTimers()`); inactive
  WebViews are paused (`onPause()` + `pauseTimers()`). All WebViews are
  paused when the app goes to the background and only the active one is
  resumed when it returns to the foreground.
- The per-WebView `setInterval(report, 2000)` title poll is removed. Title
  changes are now reported only by the `MutationObserver` in the active
  WebView and by a one-time title read when switching services.
- **Behaviour change (accepted):** badges for inactive services are no
  longer updated in real time by polling. OS notifications remain the
  signal for new messages while a service is not being viewed.
- `WebViewManager.destroyAll()` is now wired to the ViewModel lifecycle
  (`MainViewModel.onCleared()`). Under memory pressure
  (`onTrimMemory` at `TRIM_MEMORY_MODERATE` or above) inactive WebViews
  are evicted oldest-unused first — never the active one, never on a
  timer. Eviction destroys the WebView object only; cookies and WebView
  storage live in the app data directory and survive, so an evicted
  service reloads with its session intact.
- New pure-Kotlin `LazyWebViewRegistry` (no Android imports) holds the
  lazy/pause/eviction decisions, covered by unit tests
  (`LazyWebViewRegistryTest`).

## [0.1.0] — 2026-12-04

- First prerelease (debug): 5 built-in services (WhatsApp, Telegram,
  Messenger, Instagram, X) in WebViews with desktop user-agent, unread
  badges parsed from page titles, OS notifications on unread rise in the
  background, Settings (services, notifications), adaptive
  NavigationSuite, edge-to-edge UI.
- Debug-signed APK only; no release keystore yet.
