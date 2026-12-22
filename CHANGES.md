# Changes

## 0.1.0 preview 2 • 2026-12-22

A new design, a new name and forms that fill themselves in. The app is now **ERP Mobile**, for any ERPNext site.

- **New look, built from scratch** in Jetpack Compose: a home screen that follows your modules, calmer lists and documents, one accent colour, matching light and dark modes, and a logo of its own.
- **Documents read like a page**: the name and the amount first, only filled-in fields, names instead of codes, and everything linked or said about it in two tabs.
- **Forms fill themselves in.** A customer or supplier brings its price list, currency, address and taxes. An item brings its name, unit, price and warehouse. A product brings its bill of materials.
- **Missing something?** The form counts the required fields that are left and leads to the first one.
- **Shop floor**: job timers, output, materials and stock with large buttons at the bottom. The quantity made always starts empty.
- **Reports** with charts, sorting by any column, a total that stays in view, and filters taken from the report.
- **Search** shows amount, date and status, sorted by kind of document.
- **Text size and appearance** are yours to choose in Profile, on top of the phone's own settings.
- **Faster**: saved copies appear at once while fresh data loads.
- **Fixed**: documents would not open on sites that redirect addresses ending in a slash.
- **Fixed**: changing the item in a row kept the old item's name and price.
- **Fixed**: reports that are normally prepared in the background came back empty.
- MIT licence, a contributing guide, and photos taken only from the sample workshop.

## 0.1.0 preview • 2026-12-21

First integrated Android preview. It consolidates six development areas in one installable build.

- Native Android app with Rust authentication, configurable HTTPS site, OAuth PKCE, password and OTP, encrypted sessions and a signed update channel for configured releases.
- Workspace navigation, lists, search, form tabs, links, child data, offline samples and cached reads.
- Editing, document actions, mapping, attachment and workflow code behind a write gate. Debug builds keep it closed.
- Stock and manufacturing shortcuts, scanner, quality inspection and order views.
- Report tables, charts, PDF sharing, background checks, draft queue, HR and CRM shortcuts.
- Rust desktop tests, Android integration tests, separate distribution flavors, release automation and staff documentation.

See [verification](docs/VERIFICATION.md) for the test results and remaining release gates.
