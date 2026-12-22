# ADR 0001 — Native Android shell with portable Rust core

Accepted for the Android preview, 2026-12-21. The interface part was replaced by [ADR 0002](ADR-0002-compose.md).

The initial survey considered Tauri 2 with Leptos WASM, Dioxus mobile, and native Android views. Tauri and Leptos provide a Rust UI and shared browser rendering. They add a second compilation target, WebView lifecycle, and plugin boundaries for secure storage, document intents, the package installer, jobs and camera access. Dioxus mobile has a WebView path, while its alternative native renderer was experimental at evaluation. Forms and plugin maturity matter more than sharing Android presentation with a future platform.

We selected Android platform views and Kotlin with a narrow JNI boundary. The Android SDK provides the installer, activity navigation, file grants and hardware-backed key management when supported. AndroidX WorkManager schedules sync. ZXing handles offline scanning. Rust owns the ERP engine, including reqwest with rustls, rusqlite with bundled SQLite and signed manifests. No OpenSSL dependency. Dependencies are pinned in Cargo.lock and Android build scripts. The Android layer can be replaced on a future platform, but the UI will require a separate implementation. There is no iOS build.

Reference points include [Tauri mobile](https://v2.tauri.app/start/prerequisites/), [Leptos](https://book.leptos.dev/), [Dioxus](https://dioxuslabs.com/), [Android Keystore](https://developer.android.com/privacy-and-security/keystore) and [Frappe v16 API routes](https://github.com/frappe/frappe/blob/ecba56a120e6b251d74146d4f7727887222973db/frappe/api/v2.py).
