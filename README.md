# Lumevo ERP for Android

A native Android client for self-hosted ERPNext and Frappe. The Rust core handles authentication, metadata, field rules, queries, caching, draft sync and signed update manifests. Kotlin renders Android views. The app supports one HTTPS site and account at a time. Frappe v16 is the target.

**Preview status** — The debug APK blocks ERP changes. Choose **Explore sample data** on the sign-in page to browse synthetic records offline. Production signing, live interoperability, real workflows and performance acceptance are still pending. See [verification](docs/VERIFICATION.md) for tested scope and limits.

## Connect

Enter a site URL, with no desk path or credentials. For a site with an OAuth public client, enter the client ID and choose **Continue with browser**. The app selects Lumevo's public ID only on its exact origin. Alternatively choose **Use a password** and complete OTP if required. Never send login details to the project maintainers.

For another site, create a public OAuth Client in Frappe Desk with Authorization Code, response type Code, scope `all` (or `openid all`), redirect and default redirect `in.lumevo.erp://oauth/callback`, and PKCE S256 support. Keep consent enabled. No client secret goes into the app. Share a setup QR containing e.g. `in.lumevo.erp://setup?site=https%3A%2F%2Ferp.example.org&client_id=PUBLIC_ID`. Confirm the site on screen before signing in. There is no automatic client registration.

## Build locally

Install Git, Rust stable (tested with 1.100.0), JDK 17, Android SDK platform 36, build tools 35.0.0 and NDK 27.1.12297006. Set `JAVA_HOME`, `ANDROID_HOME` and `ANDROID_NDK_HOME`. Run from the checkout root.

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
cargo test --workspace --locked
bash scripts/build-native.sh
cd android
bash gradlew :app:assembleSideloadDebug
adb install -r app/build/outputs/apk/sideload/debug/app-sideload-debug.apk
```

On Windows use [scripts/build.ps1](scripts/build.ps1) in PowerShell. To run the Android integration tests, connect an arm64 device and run `./gradlew :app:connectedSideloadDebugAndroidTest` from android. The phone tests use a local socket and synthetic credentials. They do not require an ERP login. Always rebuild Rust before Gradle after a native change.

## Distribution

Pushes and PRs build both variants. On main, Actions provides a read-only preview artifact. CI runners use temporary debug signing identities. Reinstalling an APK signed by a different key requires removing the previous preview and loses local data. Use the same signing key throughout any production deployment.

Read the [owner release guide](docs/RELEASE.md) before creating a stable tag. The sideload channel checks a detached Ed25519 signature, APK SHA-256, Android identity, version and certificate before handing off to the system installer. A configured channel checks at launch when due. The Play flavor excludes self-installation. There are no production secrets in the source.

[Staff guide](docs/USER-GUIDE.md) · [Architecture](docs/ARCHITECTURE.md) · [Stack decision](docs/ADR-0001-stack.md) · [Privacy](docs/PRIVACY.md) · [Changes](CHANGES.md) · [Test plan](docs/VERIFICATION.md)
