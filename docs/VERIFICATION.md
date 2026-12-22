# Verification and open work

This is a preview. It is not a 1.0, and no production use is claimed.

## Checked on 22 December 2026

| What | How | Result |
| --- | --- | --- |
| Rust engine | `cargo test --workspace --locked` on the desktop: six upstream DocTypes, field expressions, formats, reports, routes, filters, PKCE, token refresh, OTP, sessions, cache isolation, offline drafts, update signatures | 35 passed, 1 optional test skipped |
| Bridge and sample | `BridgeTest` on a realme RMX3031, Android 13: Keystore, the write barrier, loopback sign-in, offline reading, every sample list and document, names of links, row totals, icons, links | 8 passed |
| Reading a real site | Read-only use against a live Frappe and ERPNext v16 site: home, modules, number cards, charts, lists, documents, linked documents, activity, a stock report and search | Displayed correctly. The server's change log showed no writes |
| Auto-fill answers | The item and party lookups were called on the same live site and compared with what the app expects | Matched |
| Creating and changing | In the sample workshop on the phone: new order with a customer and an item, save, submit, create a delivery note, comment, cancel, job timer, output, production entry | Worked |
| Release build | The minified build, signed with a local debug key, used with sample data on the phone: home, a new order, a report | Worked. Cold start 0.3 seconds |
| Appearance | The main screens in light, in dark and with the largest text | Reviewed |

## Not proven yet

- **Writing to a real site.** Saving, submitting, cancelling, workflows, attachments, stock postings and the draft queue have only met the sample workshop and automated tests. Try them on a test site first.
- **Auto-fill inside a real form.** The server's answers are checked. The filled form has not been saved to a real server.
- **Sign-in variety.** Password with OTP, company single sign-on and restricted roles on real sites.
- **Signed releases.** No production key exists in this repository, so the production-signed build, self-update and the upgrade from one version to the next are untested on a phone.
- **Scale and speed.** Lists with thousands of rows, very large documents, slow networks.
- **TalkBack**, tablets and landscape.

## Known limits

The app does not run client scripts, custom buttons or web components from a site. Rich text is edited as plain paragraphs. Reports and dashboards that depend on their own JavaScript may show fewer filters, or need the desk. Insights opens in the browser.

## Phone checklist

Use the sample workshop, or a throwaway site with a signed build that allows changes.

| Area | Try this |
| --- | --- |
| Sign-in | Enter an address, sign in with a password and with a code, sign out, sign in through the browser from a setup QR code |
| Home | Compare modules with the desk, open a shortcut, a recent document and something assigned to you |
| Lists | Status, filter, order, search, scroll past 40 rows, pull to refresh, then the same with no connection |
| Documents | All tabs, a table row, linked documents, a comment, print to PDF, share, open in browser |
| Forms | New order from nothing: save with gaps, choose a customer and items, change an item, scan one, save, edit, submit, create from it, cancel, amend |
| Shop floor | Start, pause and resume a job, record output, move materials, record production, stock check, scan a batch |
| Offline | Save a new draft with no connection, reconnect, send it, and change the same document in the desk first |
| Reports | Filters, sorting, sideways scrolling, export |
| Alerts | Receive one with the app closed, open it, mark all as read |
| Looks | Light, dark, largest text, TalkBack on the sign-in, list, document and form screens |
| Updates | Upgrade from one signed version to the next, and refuse a tampered file |

## Optional test against a site

Only on a **disposable** HTTPS Frappe v16 site with ERPNext. Set `ERP_TEST_SITE`, `ERP_TEST_USER` and `ERP_TEST_PASSWORD` in a local secret store, and `ERP_TEST_CONFIRM` to `disposable:https://your-test-origin`. Run `cargo test --locked -p erp-core --test test_site -- --ignored`. It signs in and reads the desk start-up, Item metadata and a list. Never put credentials in source or test output.
