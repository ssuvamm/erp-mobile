# Contributing

Thank you for trying ERP Mobile. Use it, change it, send changes back, or fork it and build your own. The licence is MIT. [How we treat each other](CODE_OF_CONDUCT.md) is short and applies everywhere here.

## Ways to help

- **Try it.** Install a build, open **Look around with sample data**, or connect it to your own ERPNext site. Tell us what was confusing, slow or missing.
- **Report a problem.** The [issue form](../../issues/new/choose) asks for what is needed: the app version, your Frappe and ERPNext versions, the DocType or report, what you did, and what you expected. Never post passwords, tokens or real business data. A screenshot from the sample workshop is ideal.
- **Ask, or show what you made**, in the [discussions](../../discussions).
- **Send a change.** Small, focused pull requests are easiest to review. For something big, open an issue first so nobody builds the same thing twice.

Good first areas: report filters that are not recognised, DocTypes that read badly, translations, accessibility, tablets, and testing against Frappe v15.

## Your first change

1. Fork the repository, clone your fork and make a branch: `git switch -c clearer-stock-check`.
2. Set up as below and install the preview. **Look around with sample data** needs no server.
3. Make the change. Most screens are one file under `android/app/src/main/java/in/lumevo/erp`.
4. Push the branch and open a pull request. Drafts are welcome when you want an early opinion. Every pull request is built and tested by GitHub, without any keys.

Reviews say what to change and why. If a comment is unclear or you disagree, say so: the reason counts, not who gives it. If a review takes too long, a friendly nudge is fine.

## Set up

You need Git, stable Rust, JDK 17, and the Android SDK with platform 36, build tools 35.0.0 and NDK 27.1.12297006. Set `JAVA_HOME`, `ANDROID_HOME` and `ANDROID_NDK_HOME`.

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
cargo test --workspace --locked      # the engine, no phone needed
bash scripts/build-native.sh         # the Rust library for Android
bash scripts/phone.sh install        # build and install on a connected arm64 phone
```

`scripts/build.ps1` does the same on Windows. Rebuild the Rust library after every change under `crates/`.

## Where things are

| Path | What it holds |
| --- | --- |
| `crates/erp-core` | The engine: sign-in, API client, metadata, field rules, formatting, cache, offline drafts, updates. Plain Rust, tested on the desktop. |
| `crates/app` | The thin JSON bridge between Android and the engine. |
| `android/app/src/main/java/in/lumevo/erp` | The app, in Kotlin and Jetpack Compose. `App.kt` is shared state and navigation, `Ui.kt` the components, the rest one file per area. |
| `Sample.kt` | A pretend ERPNext site in memory. New features need sample data so they can be tried and photographed safely. |
| `docs/` | [Architecture](docs/ARCHITECTURE.md), [decisions](docs/DECISIONS.md), [test status](docs/VERIFICATION.md), [releases](docs/RELEASE.md) |

## House rules

**Never test writes on a real site.** Use the sample workshop, or the throwaway ERPNext server below. Debug builds refuse to change anything on any other server, and that guard stays.

**It must work for any site.** No company names, site addresses or client IDs in the code. Anything about a DocType should come from its metadata. Hand-made screens are for flows many companies share.

**Keep it calm.** The design rules, in short:

- The page is white paper. Rows run from edge to edge (`Rows`), and space and thin lines set groups apart. No boxes around lists, fields or sections.
- A tinted `Panel` is for a total or progress. The deep colour is for the top of Home, main buttons and a job that is running, with mint only on top of it.
- Say what the thing is first, then the number that matters, then the rest. Hide empty fields.
- Labels stand over their values, two short ones to a line, as on the desk. With large text everything goes under each other (`roomy`).
- One main action per screen, in the bar at the bottom. Rare actions go in the menu.
- Green words can be tapped. Links inside a document stay in plain ink with a small arrow. A state is a coloured dot and a word (`Pill`).
- Use `Type`, `erp` colours and the components in `Ui.kt`. No new font sizes, no loose hex colours. Amounts in a column use `Type.money`.
- Touch targets are at least 48 dp, icons that act alone have a label, light and dark must work, and so must the largest text size.
- Errors say what happened and what to do next. Never show a stack trace.

**Keep it safe.** Tokens stay in the Android Keystore. Do not log responses. Do not run scripts that come from a server.

**Keep it small.** Prefer the platform over a new dependency, and explain any you add. Icons come from Lucide (`scripts/icons.py`). ERPNext's own icon artwork is GPL and must not be copied in.

## A throwaway ERPNext server

With Docker, about 8 GB of disk and a phone connected by adb:

```bash
docker compose -p erp-mobile-test -f scripts/test-site/compose.yml up -d
bash scripts/test-site/seed.sh                       # made-up customers, items, a bill of materials, a workflow
adb reverse tcp:8099 tcp:8099
ID_SUFFIX=.look bash scripts/phone.sh install        # a second copy with its own data
```

`bash scripts/test-site/test.sh` installs a separate copy of the app that signs itself in there, then saves, submits and posts through the app's own screens, and `test.sh offline` does it with the connection cut. The tests refuse any other site. `docker compose -p erp-mobile-test -f scripts/test-site/compose.yml down -v` removes everything.

## Before you open a pull request

1. `cargo fmt --all` and `cargo test --workspace --locked` pass.
2. The app builds, and you tried the change on a phone in light, in dark and with the largest text.
3. User-visible changes have a line in [CHANGES.md](CHANGES.md).
4. The pull request says what changed and why, with sample-data screenshots for anything visual.

`scripts/tour.sh` photographs the main sample screens into `screenshots/`, which git ignores. `scripts/readme-photos.py` makes the README pictures from them.

## Making your own version

Change `applicationId` (also in `scripts/phone.sh` and `scripts/test-site/test.sh`) and the `in.lumevo.erp` address scheme (in `AndroidManifest.xml`, `MainActivity.kt` and `crates/erp-core/src/auth.rs`), the name and colours in `res/values/styles.xml`, the logo in `res/drawable`, and `UPDATE_URL` in `android/app/build.gradle`. Then run `bash scripts/setup-signing.sh` in your fork for keys of your own; [the release guide](docs/RELEASE.md) has the rest. "ERPNext" and "Frappe" are names of their projects: say your app works with ERPNext, not that it is ERPNext.
