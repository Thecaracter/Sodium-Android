## Sodium-Android v0.1.0 — first prerelease (debug)

Native Kotlin rewrite of Sodium for Android. All your messaging services in one place.

### Included

- 5 built-in services: WhatsApp Web, Telegram Web, Messenger, Instagram, X — each in its own WebView with desktop user-agent, logins kept between sessions.
- Unread badges on the navigation bar/rail.
- OS notifications when unread rises in the background (tap to open the service).
- Settings: enable/disable services, notification toggle.
- Adaptive UI (bottom bar on phones, rail on tablets) and edge-to-edge.

### Install

Download `app-debug.apk` below, allow install from unknown sources, open it, and log in to each service once.

### Please note

- **This is a debug-signed prerelease** (v0.1.0). It is installable and usable, but it is not a Play Store release build and has no release keystore yet.
- Known limits: one WebView per enabled service stays alive (memory grows with services); unread comes from page titles only; notifications are count-only and only while the app is in the background; no JS dialogs or file chooser.

### Source

https://github.com/Thecaracter/Sodium-Android
