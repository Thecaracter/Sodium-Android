# Changelog — Sodium-Android

All notable changes to this project are documented here. The format is
inspired by [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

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
