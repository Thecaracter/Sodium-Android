# Sodium Agent di Android — catatan desain (v0.2.0)

Port Android dari desktop agent (`Thecaracter/Sodium` main:
`docs/PLAN-AI-AGENT.md`, `src-tauri/src/agent.rs`, `ui/main.js`).
Baca sebelum mengubah tool, memori, atau Telegram.

## Ringkas

- Chat AI di dalam app (panel dari tombol petir di topbar) + perintah
  lewat bot Telegram (opsional, butuh token).
- LLM: API key milik user (OpenAI-compatible `/chat/completions`,
  base URL + model bisa diatur di Settings → Agent). Tidak ada key
  yang di-hardcode, tidak ada klaim free-tier.
- Tool hanya berjalan di layanan yang sedang aktif. Tidak ada
  scraping WebView latar belakang.
- Tidak ada dependency Gradle baru di batch ini: semua pakai
  framework/JDK (`HttpURLConnection`, `AndroidKeyStore`,
  `DownloadManager`, `PrintManager`, `WebView`).

## Peta tool desktop → Android

| Desktop | Android | Catatan |
|---|---|---|
| `get_current_url` | Ya | Judul + URL layanan aktif |
| `scrape_text` | Ya | JS DOM walker dari `agent.rs`, clip 9000 karakter |
| `scrape_structured` | Ya | Scraper Shopee/Tokopedia Seller + generic fallback (JS sama) |
| `navigate` | Ya | Pindah layanan dulu, lalu load URL; domain check exact-or-dot-suffix (`UrlUtils`) |
| `wait_for_element` | Ya | Poll JS `document.querySelector`, max 5 s |
| `click` | Ya | JS click by selector/teks; **selalu konfirmasi** |
| `type_text` | Ya | Set value + dispatch events; **selalu konfirmasi** |
| `capture_screenshot` | Ya | `WebView.capturePicture` → PNG di `agent-screenshots/` (app-private); thumbnail di chat; **konfirmasi** |
| `print_page` | Ya | `PrintManager` + `WebView.createPrintDocumentAdapter`; **konfirmasi** |
| `request_confirm` | Ya | Kartu Ya/Batalkan di panel + jawaban YA/TIDAK di Telegram; kedaluwarsa 60 detik (two-path confirmation) |
| `write_file` | Ya | Hanya di `agent-files/` (app-private); **konfirmasi + tanpa overwrite diam-diam** (file yang sudah ada butuh konfirmasi overwrite eksplisit) |
| `read_csv` | Ya | Parser CSV murni; deteksi delimiter **termasuk semicolon** (standar ekspor Excel Indonesia) |
| `read_sheet` | TIDAK | Butuh Google Sheets auth yang app ini tidak punya. Agent menjawab jujur "tidak bisa". |
| `list_skills` / `read_skill` | TIDAK | Tidak ada skill store di perangkat. Memori adalah store-nya. |
| `remember` / `forget_memory` | Ya | **Konfirmasi + provenance** (sumber + waktu). Lihat Memori di bawah. |
| Order poller 10 menit | TIDAK | Butuh layanan seller + background scheduling; belum ada di batch ini. Scraper terstruktur tersedia sebagai tool. |

## LLM

- Endpoint: `POST {base}/chat/completions`, `tools` + `tool_choice: auto`,
  `max_tokens: 2048`, 6 pesan riwayat terakhir (dipotong 1500 karakter),
  loop tool max 10 langkah — sama seperti desktop.
- Daftar model: `GET {base}/models`, difilter (buang `embedding` / `whisper`).
- Tanpa key: panel menampilkan state setup ("Belum diatur — buka
  Pengaturan → Agent"), bukan chat palsu.

## Memori

- Desktop: SQLite + FTS5 + embeddings (ONNX). Android batch ini:
  **JSON + index keyword di memori** (`AgentMemory.kt`), disimpan di
  DataStore sebagai JSON. Tanpa SQLite/FTS5 dan tanpa embedding
  (tanpa ONNX di mobile dulu) — recall memakai overlap keyword.
- Setiap fakta menyimpan `source` (panel/telegram) + `createdMs`.
  Daftar + hapus per item + hapus semua ada di Settings → Agent.
- `remember` / `forget_memory` selalu lewat konfirmasi dulu
  (risiko prompt-injection dari fakta tersimpan, checklist desktop).

## Kunci & token

- API key LLM + token bot Telegram dienkripsi **AndroidKeyStore
  AES-256-GCM** (`SecretCodec.kt`); tidak ada fallback plaintext.
  Gagal enkripsi → penyimpanan ditolak + pesan error di Settings.
- Kunci KeyStore tidak bisa diuji di JVM unit test — kontrak
  round-trip diuji dengan codec AES/GCM in-memory di test;
  jalur KeyStore diverifikasi lewat kompilasi CI + tes HP.

## Telegram

- Bot API polling di foreground service (`TelegramPollerService`,
  `dataSync`, long-poll 20 detik, `getUpdates` offset persisten).
- **Satu chat pemilik**: chat terikat saat pertama kali mengirim
  `/start` ke bot; chat lain diabaikan. Bisa diputus di
  Settings → Agent → "Putuskan chat pemilik".
- **Tidak pernah mengeksekusi saat app terkunci PIN** (bug desktop
  checklist (a) — di sini diperbaiki, bukan diulang): perintah yang
  masuk saat terkunci dijawab "app terkunci" dan tidak dijalankan.
- Konfirmasi dua jalur: kartu di panel atau YA/TIDAK di Telegram,
  kedaluwarsa 60 detik.
- Pesan Telegram dibatasi 4096 karakter (split otomatis).
- Emoji boleh di pesan Telegram, **tidak boleh di UI app**
  (aturan no-emoji desktop).
- Tidak ada boot receiver: setelah reboot, buka app sekali untuk
  melanjutkan polling.

## PIN lock

- Tool tidak jalan saat terkunci (`AgentEngine` mengecek
  `SodiumApplication.agentUnlocked`; flag in-memory, reset saat
  proses mati). Diatur saat PIN di-set/dibuka/dihapus.
- PIN tetap SHA-256 + salt; **tidak ada pemulihan** kalau lupa.

## Adblock (lihat juga `docs/` — ringkas)

- Port `adblock/youtube.js` v1.1.0 desktop (verbatim, SHA-256
  `9af071a83286acdb9dcefa929f7fa6d846a917b2b4a13bd81cd8c568df35cb94`):
  CSS hide + iklan in-stream diputar mute 16x + klik Skip.
- Injeksi di `WebViewClient.onPageFinished` (script bundel v1.1.0;
  script hasil unduh menimpa bila lebih baru), re-injeksi saat
  toggle berubah.
- Aturan efektif: **global ON DAN per-service opt-in** (default
  off) DAN URL YouTube. Hanya di layanan YouTube.
- Update: `adblock/manifest.json` dari repo ini
  (`Thecaracter/Sodium-Android` raw); unduh hanya bila versi
  lebih baru.
- **Best-effort**: YouTube sering mengubah DOM iklannya; tidak
  semua iklan terblokir. Jangan klaim sebaliknya.

## Perbaikan HP di batch yang sama (2026-12-06)

1. **Bottom bar tertutup navigation bar sistem** (itel P661N,
   3-button nav): `enableEdgeToEdge()` + bar tidak menghormati
   `WindowInsets.navigationBars`. Perbaikan: topbar
   `statusBarsPadding()`; bottom bar HP `navigationBarsPadding()`
   di dalam latar chrome (tinggi bar tetap 64dp); rail tablet
   kedua padding; layar PIN lock kedua padding.
2. **Fresh install mulai kosong**: tidak ada lagi seed 5 layanan
   otomatis. Flag DataStore `onboarding_completed`, diset hanya
   saat user menambah layanan pertama, mengetuk "Lewati", atau
   clear-all. Migrasi: user v0.1.0 yang sudah punya layanan
   tetap dipertahankan (terdeteksi dari key lama
   `enabled_service_ids` / `last_service_id` /
   `notification_permission_asked`); Settings → Layanan punya
   aksi "Hapus semua layanan" dua langkah (juga menghapus cookie
   — WebView Android berbagi satu cookie store, jadi menghapus
   WebView saja tidak logout — plus membatalkan notifikasi,
   menghancurkan WebView, menghapus layanan terakhir).

## Yang belum ada (jujur)

- Split view (rencana tablet saja, nanti).
- Order poller 10 menit, `read_sheet`, `list_skills`/`read_skill`
  (alasan di tabel di atas).
- Mode notifikasi per layanan (allow/default/deny).
- Zoom penuh halaman (saat ini text-only via `textZoom`).
- Update check hanya membuka halaman releases.
- Unduhan lewat DownloadManager tanpa progress ring di app.
