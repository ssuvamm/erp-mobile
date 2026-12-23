<p align="center"><img src="docs/images/logo.svg" width="96" alt=""></p>
<h1 align="center">ERP Mobile</h1>
<p align="center">A fast, calm Android app for your own ERPNext or Frappe v16 site.<br>Free, open source, and not tied to any company or hosting.</p>

<p align="center">
  <a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/ssuvamm/erp-mobile?label=download&color=007453" alt="Download the newest release"></a>
  <a href="../../actions/workflows/android.yml"><img src="https://github.com/ssuvamm/erp-mobile/actions/workflows/android.yml/badge.svg?branch=main" alt="Build status"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-MIT-blue" alt="MIT licence"></a>
</p>
<p align="center">
  <a href="#try-it">Try it</a> · <a href="docs/USER-GUIDE.md">User guide</a> · <a href="#build-it">Build it</a> · <a href="CONTRIBUTING.md">Contribute</a> · <a href="CHANGES.md">What is new</a>
</p>

<p align="center">
  <img src="docs/images/home.png" width="24%" alt="Home: search, a running job, the modules and recent documents">
  <img src="docs/images/work.png" width="24%" alt="Work: the running job, assigned tasks and shop-floor tools">
  <img src="docs/images/list.png" width="24%" alt="Sales orders grouped by day, with amounts and statuses">
  <img src="docs/images/document.png" width="24%" alt="A sales order with its customer, items and actions">
</p>
<p align="center">
  <img src="docs/images/job.png" width="24%" alt="A job card with a running timer">
  <img src="docs/images/item.png" width="24%" alt="Adding an item to a new sales order">
  <img src="docs/images/report.png" width="24%" alt="A report with a chart, a sortable table and a total">
  <img src="docs/images/home-dark.png" width="24%" alt="Home in dark mode">
</p>
<p align="center"><sub>Every picture shows the made-up workshop that comes with the app.</sub></p>

## What it does

- **Everything on your site.** Lists, documents and reports are built from your own DocTypes, so custom fields, custom DocTypes and permissions carry over. The home screen follows your site's modules.
- **Made for the shop floor.** Start and pause job timers, record output, move materials, check stock, scan barcodes and QR codes.
- **Forms that help.** Choosing a customer or an item fills in the name, unit, price list, price and taxes, as the web desk does. Saving with gaps shows you the first one.
- **Quick, and useful without a signal.** What you opened before appears at once and stays readable offline. Drafts saved offline are sent when the connection is back.
- **Many at once.** Select several documents in a list to submit, approve, assign, print or change them together.
- **The rest of the work too.** Submit, cancel, amend, workflows, comments, files, assignments, PDF printing, approvals, attendance, leads and alerts.
- **Private.** The app talks only to your site. There is no account with us, no tracking and no server in between. Sign-ins are encrypted with a key that never leaves the phone.

## Status

This is an early release, version 0.1. Selling, buying, making, stock and offline work have been tested with real saves on a throwaway ERPNext v16 server, and reading on a live one. **It has not yet run anyone's business**, so start with a few documents and check them on the web. [What has been tested and what has not](docs/VERIFICATION.md) is written down in full.

## Try it

You need an arm64 phone with Android 8 or newer.

1. On the phone, download **erp-mobile.apk** from the [latest release](../../releases/latest) and open it. Android asks once whether your browser may install apps.
2. Tap **Look around with sample data**. You get a small pretend workshop that you can change freely.
3. To see your own site, enter its address and sign in with your usual email and password. The app starts read only; **Profile → Allow changes** turns on editing, within your own permissions.

New versions show up inside the app. It checks that each one was signed by this project before it offers to install it.

Your site must be reachable over HTTPS. If you prefer signing in through the browser, an administrator can [set it up once](docs/USER-GUIDE.md#for-administrators-sign-in-through-the-browser) and share a setup QR code.

Then tell us what you think: [report a problem or an idea](../../issues/new/choose), or ask in the [discussions](../../discussions).

## Build it

You need Git, stable Rust, JDK 17, and the Android SDK with platform 36, build tools 35.0.0 and NDK 27.1.12297006. Set `JAVA_HOME`, `ANDROID_HOME` and `ANDROID_NDK_HOME`.

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
cargo test --workspace --locked      # the engine, no phone needed
bash scripts/build-native.sh         # the Rust library for Android
bash scripts/phone.sh install        # build and install on a connected phone
```

On Windows, `scripts/build.ps1` does the same in PowerShell.

That installs a preview next to the released app. It has its own data and never changes a real site; the sample workshop and a [throwaway ERPNext server](CONTRIBUTING.md#a-throwaway-erpnext-server) are there to try changes. A build for daily use has to be signed with your own key, which `scripts/setup-signing.sh` sets up. The [release guide](docs/RELEASE.md) explains how, including updates that install themselves.

## Contribute, or make it yours

Fixes, ideas, translations and bug reports are all welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md), or pick a [good first issue](../../issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22). Security problems go [here, privately](SECURITY.md). You may also fork it and ship your own version under your own name: the last section of that guide lists what to change.

## How it is built

The engine is Rust: sign-in, API client, field rules, formatting, cache and the offline queue. The screens are Kotlin with Jetpack Compose. [Architecture](docs/ARCHITECTURE.md) · [Decisions](docs/DECISIONS.md) · [User guide](docs/USER-GUIDE.md) · [Privacy](docs/PRIVACY.md) · [Changes](CHANGES.md)

## Licence

[MIT](LICENSE). Fonts, icons and libraries keep their own licences, listed in [NOTICES](docs/NOTICES.md).

ERP Mobile is an independent project. It works with ERPNext and Frappe and is not made or endorsed by Frappe Technologies.
