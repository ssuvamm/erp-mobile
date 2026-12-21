# Verification and open work

This is a combined engineering preview. No 1.0 acceptance or production rollout is claimed.

## Completed locally

- Rust desktop suite — 35 passed. One optional disposable-site test is ignored by default. Covers six upstream schemas, field expressions, reports, routes, filters, PKCE, refresh, OTP, sessions, cache isolation, draft failures and manifest signatures.
- Android 13 on a realme RMX3031 — four tests passed with the Android test runner. They cover Keystore round trips, the write barrier, loopback login, an offline document read, deep links and six sample DocType list and form models. Manual smoke test reached sign-in, sample Home, Manufacturing, Work Order, WO-0042 and its linked BOM.
- Built arm64 Android debug variants, minified unsigned sideload release and unsigned Play bundle. Verified the preview APK signature and installed it. Production key continuity and the installer upgrade path still need a two-version signed test.

## Phone checks by development area

| Area | Test on a phone | Outstanding evidence |
| --- | --- | --- |
| Sign-in | Confirm origin, complete OAuth and OTP, reopen Home and compare sidebars | Real account and role coverage |
| Reading | Open a list and child table, sort and search, disconnect and revisit | Full server permissions, large lists and verified domain links |
| Editing | Create and edit a disposable draft, add an attachment, run workflow, cancel and amend | Requires an isolated site and build with writes enabled |
| Production | Run a test job, scan a test batch, transfer materials, finish production and inspect a receipt | Stock ledger and HR/CRM validation on test data |
| Reports and sync | Compare stock balance with Desk, export, print, receive an alert, trigger a timestamp conflict | Real exports, socket events, delayed jobs and replay |
| Release | Compare cold start, 1,000-row scrolling, large fonts, TalkBack and dark mode. Test a signed upgrade and a rejected tampered APK | 2 second and 60 fps targets unmeasured, release credentials absent |

## Boundaries

Arbitrary client scripts and Vue widgets are not run. Rich text editing uses source text. Custom reports with generated filters, custom charts, site-specific mapping buttons and custom workflows can require Desk. Insights opens the system browser and can require a browser sign-in. Native chart rendering currently uses bars. The phone loads 40 records per request and keeps loaded views, so large lists need profiling. The sample demonstrates a subset of navigation, records, filters and notifications. It is not a full test server.

## Optional integration test

On a **disposable** HTTPS Frappe v16 site with ERPNext, configure the environment variables ERP_TEST_SITE, ERP_TEST_USER and ERP_TEST_PASSWORD in a local secret store, plus ERP_TEST_CONFIRM set to `disposable:https://your-test-origin`. Run `cargo test --locked -p erp-core --test test_site -- --ignored`. The test rejects the production host. It creates a test session and checks Desk bootstrap, Item metadata and listing. Never put credentials in source or test output.
