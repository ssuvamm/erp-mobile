# Design review brief

You are a senior mobile product designer giving an independent, honest review. You have not seen this app before.

**The app.** A free, open-source Android client for ERPNext/Frappe v16, for anyone who runs an ERPNext site. Native Jetpack Compose. It covers every DocType from server metadata (lists, documents, reports), plus hand-made shop-floor screens. Users: shop-floor workers, store keepers, sales people and owners, on mid-range phones, often one-handed and in a hurry.

**The bar.** The owner said an earlier version looked "very ordinary and too cluttered" and that the ERPNext v16 web desk is "very intuitive and organized". The app should feel as organised as the desk (app, module, list, document), be calm and quick to scan, and score above 9.5 out of 10.

**Constraints.** The structure of a document (tabs, sections, field labels, status words) comes from the server and differs per site, so ideas must work for any DocType. Icons are Lucide. Font is Inter. Touch targets are at least 48 dp. Profile lets people choose the text size (small to largest) and light, dark or the same as the phone. The accent is pine `#007453` in light mode and mint `#7BF2BC` in dark; score it like the rest. Dates inside a document and in filters follow the format the site's administrator chose, as in the desk; lists use short dates.

**Look at** every PNG in `screenshots/tour/` (names ending in `-dark` are the same screens in dark mode, `-large` with the app's largest text; sample data, 1080x2400, a 360 dp wide phone; the Android status bar and keyboard are not ours). Open no other screenshot folder or file. Do not change any source file, do not run builds, and do not touch the phone.

**What a still cannot show.** The heading of a document scrolls away and the top bar then carries its name. The arrow at the end of a tab strip lists every tab. Tapping a report's column heading sorts by it. Saving with gaps marks the empty fields in red and scrolls to the first one. Choosing an item fills in its name, unit and price.

**Answer with**

1. Scores out of 10, with one decimal: visual design, information hierarchy, ease of use, consistency, accessibility, and an overall score. Score what you see, not the effort. 9.5 means you would ship it next to the best productivity apps.
2. The specific changes that would raise your score, most valuable first. For each: the screen, what is wrong, exactly what to do instead (sizes, wording, order), and how much it would add. At most 12. Skip matters of taste.
3. Anything that works well and must not be lost, in at most 5 lines.
4. Logo: open `design/compare.png`. The name is ERP Mobile and it must not look like any company's logo. The app uses `logo-new` (last row). Say in one sentence what it shows, rank the four marks, and score `logo-new` out of 10.
