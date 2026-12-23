# Architecture

The Android app in `android/app` owns navigation, screen lifetime, local permissions and Android APIs. `crates/app` produces liberp_app.so for arm64 and an rlib for desktop tests. The portable implementation lives in `crates/erp-core`.

## Request path

1. An Android screen asks for a specific operation and JSON arguments. The account layer supplies the current site, authenticated user, access mode and a private database path. Reads run side by side. Signing in, clearing and renewing a token take the account alone, because a refresh token works once. Each screen in the back stack owns its state and cancels its requests when it closes.
2. JNI transfers the JSON string to Rust. Pure operations handle URLs, route resolution, form state, report parsing and update verification. I/O runs on a shared Tokio runtime. Form definitions are large, so the engine keeps the ones it has parsed and the app refers to them by name. Invalid input and server errors are translated to structured messages.
3. The cache layer refuses changes when writes are disabled. It stores selected GET payloads under normalized site and user with a bounded number of entries per category. Network failures allow fallback. A request marked `cache: only` returns the saved copy without a request, which is how screens appear at once and then update. Explicit permission errors do not trigger fallback. Warm launch reads an encrypted boot summary and checks the server asynchronously.
4. The Frappe transport uses reqwest with rustls and web PKI roots. Redirects are disabled. It pins session use to the chosen HTTPS origin and restricts paths to ERP APIs and file routes. The loopback exception exists for tests. OAuth uses random state and a verifier with S256. Password login can return an OTP challenge. The session cookie and CSRF token stay in the native credential envelope.
5. The Android store encrypts that envelope with AES-GCM under an Android Keystore key. Credentials never go into the SQLite response cache. A Socket.IO listener connects to the site namespace with the current cookie or bearer. A notification prompts a count refresh. WorkManager performs connected-device checks and draft sync at a nominal 15 minute interval.

## The app

`App.kt` holds the account, navigation and server calls. `Ui.kt`, `Theme.kt` and `Icons.kt` are the design system. `Home.kt` covers modules and workspaces, `Work.kt` the running job, tasks and tools, `Lists.kt` lists and filters, `FormModel.kt` with `FormScreen.kt` and `FormEdit.kt` any document, `Fill.kt` what the desk fills in when you choose a party, an item or a product, `Reports.kt` reports, number cards and charts, `Tabs.kt` search, alerts and profile, `Tools.kt` the shop floor and people screens, `Actions.kt` the menu of a document, `Bulk.kt` what is done with several documents of a list, `Items.kt` changing the items of a submitted order, and `Crash.kt` the local crash note. `Sample.kt` answers the same calls as a site from memory, including changes, so every screen can be tried and tested without one.

## Frappe interfaces

The implementation follows [Frappe v16](https://github.com/frappe/frappe/tree/ecba56a120e6b251d74146d4f7727887222973db) and [ERPNext v16](https://github.com/frappe/erpnext/tree/d22758970c61af330a666f1e2720eb8ed78750c4). The authenticated Desk payload supplies user defaults, roles, sidebars and available DocTypes. Documents come from `/api/v2/document/<doctype>/<name>` (without a trailing slash, which some proxies redirect) with a resource fallback. `get_docinfo` adds permissions, comments, files and history without marking the document as viewed. Lists use reportview with server filters. Drafts use savedocs and include the server modified timestamp. The server applies final permissions and conflict checks.

The parser evaluates a subset of field expressions. It does not execute server JavaScript. Metadata and boot structs are shared with the Rust desktop tests. Report filters are read from literal definitions and common date/default expressions. Custom client behavior can require Desk.

## Offline and releases

Network failure before a draft save can queue a simple draft. Submit, cancellation, workflows and ambiguous writes are never automatically retried. Each replay is claimed before transmission. A timeout stays uncertain for manual review. A server timestamp mismatch leaves the server copy intact and marks a conflict. The user can open the waiting version and decide to save it over the newest one. Pending drafts are sent when a request succeeds after being offline, and by WorkManager. Review the queue before clearing data.

Build flavors separate sideload updates and Play distribution. The installer permission exists only in sideload. Release assets are documented in [RELEASE.md](RELEASE.md). Every site has its own address, so the app cannot claim desk links by itself. Links are shared to it instead.
