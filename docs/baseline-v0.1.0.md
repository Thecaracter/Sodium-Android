# Baseline v0.1.0 — Sodium-Android

Recorded for the v0.2.0 plan (Fase 0). Source: audit of the live repo
`Thecaracter/Sodium-Android` at head `0de7ecc`, prerelease v0.1.0
(published 2026-12-04 16:44 WIB, release id 468952534).

## Known baseline (measured / verified from the repo)

| Metric | Baseline v0.1.0 |
|---|---|
| APK (debug) | 18,217,772 bytes (~17.4 MB) |
| Main source | 957 lines (20 Kotlin files, 1,161 lines incl. tests) |
| WebViews at cold start | 5, created eagerly in `ServiceWebViews.kt`, each with `loadUrl()` |
| Title polling | `setInterval(report, 2000)` in every WebView |
| Hidden WebViews | `Modifier.size(0.dp)` — still alive, JS still running, never paused |
| `destroyAll()` | Implemented in `WebViewManager`, never called anywhere |
| R8 / minify | `isMinifyEnabled = false`, no `shrinkResources`, debug-signed only |
| Crash reporting / Baseline Profile / StrictMode | None |

## Not measurable in this VM (must be measured on a device)

Cold-start time, PSS memory (1 service vs 5 services), idle CPU and
ANR/jank on service switching were **not** measured here: there is no
Android device or emulator in this VM, and no JDK/Android SDK was
installed at baseline time. Fase 1 acceptance requires these numbers to
be measured on the same device before/after (see plan §5.4) — no
performance claim in the v0.2.0 release notes may be written from this
document alone.

## How Fase 1 will be proven

- Cold start loads 1 WebView (provable from code + profiler log on device).
- Inactive WebViews are paused (provable from `onPause()` calls / profiler).
- Switching between all 5 services keeps login sessions (manual device test).
- No periodic 2-second wakeups from inactive WebViews (Profiler / Perfetto,
  60 s idle).
