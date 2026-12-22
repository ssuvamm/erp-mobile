# Development guide

Read README.md, docs/DECISIONS.md and docs/VERIFICATION.md first. Work from the repository root. Keep the app configurable for other HTTPS sites. Never send a live write, including submit, cancel, delete, client setup or workflow actions, without explicit owner approval for that exact document. Keep automation on fixtures, loopback or an explicitly designated disposable site. Preserve read-only preview safeguards.

Use cargo fmt --all, cargo test --workspace --locked, then build the Rust arm64 library before Gradle. Never print credentials, session payloads or raw production responses. Do not commit build artifacts, signing keys, saved site data or logs. Update CHANGES.md and the phone checklist with each build. Review upstream Frappe and ERPNext version-16 method definitions for API changes.

The app is called ERP Mobile and is for any ERPNext site: no company names, site addresses or client IDs in code, samples or docs. Follow the design rules in CONTRIBUTING.md.

On a phone, use scripts/phone.sh and scripts/tour.sh. They act only when the app is in front. Take photos only of the sample workshop, from the separate `.look` copy. Never run Gradle's `connected…AndroidTest`: it uninstalls the app and wipes its sign-in. Install the test APK of the `.look` copy and run it with `adb shell am instrument`.
