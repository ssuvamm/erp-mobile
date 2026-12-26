# Translation plan

For [issue 8](https://github.com/ssuvamm/erp-mobile/issues/8). Built so far, on Android: the site's dictionary (part of step 1), server words (step 2) and the app's own texts (step 3). Shipped language files are read and merged (`tr.rs`); Arabic (`locales/ar.csv`) is a draft that no Arabic speaker has checked, without Arabic plural forms. The Android screens mirror for right-to-left words. Month names and the short time units (part of step 5) are translated; number formats and abbreviations are not. Not built: steps 4 to 7. Arabic has been looked at on an emulator with the sample workshop, but not the date pickers, work tools, dashboards or dark mode, and never against a real site. Every text is listed in [translation-texts.csv](translation-texts.csv).

## Approach

Use the site's own translations, and ship our own only for what is missing: the site's dictionary, then our file, then English. The key is the English text, with `{0}` placeholders and `text:context` where one word has two meanings, as Frappe does it.

The desk page the app reads at sign-in carries the dictionary (`__messages`), and the app does not keep it. DocType and field labels appear to arrive in English and are translated by the desk in the browser.

## The texts

About 900, found by script in the Kotlin app (`main`), the Flutter app (from the `flutter` branch stash) and the engine. Most are in both apps.

| Kind in the list | Count | Work |
|---|---|---|
| `in Frappe` | 331 | Frappe, ERPNext or HRMS 16 already has the word. Not every language has translated all of them. |
| `ours` | 442 | Needs our own translation. |
| `has values` | 106 | Rewrite with `{0}` first, then translate. |
| `internal: keep English` | 19 | Field type names used in code. Do not translate. |

The list is a first pass. It includes some error texts that only a developer sees and some DocType names used in code, and it can miss single lower-case words and text built from pieces. Sample data is left out. Step 7 finds what was missed.

## Steps

### 1. Engine: keep the dictionary

- `crates/erp-core/src/boot.rs`: read `__messages` and the user's language from the desk page. Cache the dictionary on its own, not inside `Boot`, which is read at every start.
- New `crates/erp-core/src/tr.rs`: merge the site's dictionary over our file, and fill `{0}`.
- `crates/erp-core/src/client.rs`: one new operation that returns the merged dictionary. The apps ask once and look words up themselves, so no call per word.
- New `locales/template.csv` and one file per language, built into the engine.

### 2. Server text in both apps

A `tr()` lookup in each app, then applied to DocType names, field labels, section and tab names, select options, statuses, workflow actions, module and sidebar names.

- Kotlin: `App.kt`, then every `label()` call (41 lines).
- Flutter: `app.dart`, then every `.label` (35 lines).
- Show the translation, keep the English value for comparing, filtering and saving.
- Search on the phone must match both the English and the translated name.

### 3. App text

Wrap the `ours` and `has values` rows in `tr()`, screen by screen. Server error messages and report column names should already arrive translated; check before wrapping.

### 4. Engine text

- `format.rs`: "5 min ago", "h ago", "d ago".
- `meta.rs`, `report.rs`, `client.rs`, `form.rs`, `queue.rs`, `error.rs` and the rest marked in the `engine` column.

### 5. Dates, numbers and plurals

- Kotlin: `Locale.ENGLISH` date formats in `App.kt` (`ago`, due dates) and `Lists.kt` (month headings).
- Flutter: the same in `app.dart`, and the month names written out in `lists.dart`.
- Short amounts in reports use `L` and `Cr`.
- Plurals: one text for one, another for many ("1 required field left"). This is wrong for languages with more forms, such as Arabic and Polish; add plural rules when one of them is translated.

### 6. Outside the site's reach

These follow the phone's language, since no site is connected or the system reads them.

- Sign-in screens, in both apps.
- Android: `android:label` of the sign-in link (`styles.xml`), the notification channel name in `Native.kt`.
- iOS: the three permission texts in `Info.plist` need an `InfoPlist.strings` per language, and `CFBundleLocalizations`.

### 7. Right to left, fonts and checking

- Android: add `android:supportsRtl="true"`; three places in the Kotlin code name left or right.
- Flutter: add `flutter_localizations` from the SDK and set the direction. Check the `EdgeInsets` and `Alignment` uses (127 lines match, many only set top or bottom).
- Inter does not cover every script. Check on a phone that Hindi and Arabic fall back to a system font.
- A test language that marks every translated text, run over the sample workshop, so plain English stands out.
- One test that every text passed to `tr()` is in `template.csv`.

## Order

Step 1 and 2 first, as one change: it helps every language Frappe has and needs no translators. Then 3 to 6, then one language end to end before asking for more.

## Decided

- **Both apps**, Kotlin and Flutter, are translated. They share the engine and the files in `locales/`.

## To decide

- **First language**, and who checks it.
- **Where the words are kept**: CSV files in the repo (assumed here) or a translation service.
