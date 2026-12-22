# ADR 0002: Rebuild the interface in Jetpack Compose

Accepted 2026-12-22. Replaces the "Android platform views" part of [ADR 0001](ADR-0001-stack.md). The Rust engine and the bridge stay.

**Why.** The first preview built its screens from plain views in one scrolling column. Every action was a full-width button, lists were not recycled, there were no icons, and all 45 modules sat in one list. The owner found it ordinary and cluttered next to the ERPNext v16 desk.

**What.** Kotlin and Jetpack Compose with Material 3 parts underneath and our own small component set (`Ui.kt`). Navigation follows the desk: app, module, list, document. Screens show the saved copy first and replace it when the server answers. Formatting, field rules and report parsing stay in Rust, so numbers and dates look the same everywhere and are tested without a phone.

**Cost.** The APK grows by a few megabytes and builds take longer. A future iOS app still needs its own interface or Compose Multiplatform.

**Also considered.** Restyling the old views would have kept the single-column structure that caused the clutter. A Rust UI in a WebView was ruled out in ADR 0001 for the same reasons as before.
