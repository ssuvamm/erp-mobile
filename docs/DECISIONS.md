# Decisions

- **For every site, not one company.** The app is named ERP Mobile and carries no company's name, address or client ID. Any HTTPS site works. The app ID is `io.github.ssuvamm.erpmobile`. The code package and the address scheme `in.lumevo.erp` are older and stay as internal identifiers, because changing the scheme breaks OAuth clients that are already registered.
- **Android first.** Android 8 and newer, arm64, one site and account at a time.
- **Rust engine, Compose screens.** See [ADR-0001](ADR-0001-stack.md) and [ADR-0002](ADR-0002-compose.md).
- **Metadata first.** Every DocType gets a list, a document view and a form from its own definition. Hand-made screens exist only for flows many companies share: jobs, work orders, stock, scanning, approvals, attendance and leads.
- **The desk's scripts are not run.** The few that decide what a document says (party, item, price, exchange rate, bill of materials) are repeated in `Fill.kt` with the same server methods. The server still checks everything when it saves.
- **Preview builds cannot write.** Debug builds refuse every change to a real site, in Kotlin and again in Rust. Release builds start read-only and ask before allowing changes. The one exception for debug builds is a site at the phone's own address (`http://127.0.0.1`), which only a throwaway server connected through `adb reverse` can have. That is also the only address accepted without HTTPS.
- **Unsaved work outlives the app.** What is typed is kept, encrypted, when the app goes to the background, and put back on the next start.
- **Newer copies are never overwritten silently.** Every save carries the time of the copy it started from. Only the user can decide to put their version over a newer one.
- **Crash notes stay on the phone.** After a crash the app keeps the names of the classes and functions involved, without any data, and offers to share them. Nothing is sent by itself.
- **Submitting never waits.** Only drafts can be saved offline. Whatever posts stock or money needs the server's answer.
- **Password or browser sign-in.** A password works everywhere. OAuth with PKCE is used when the site has a public client, whose ID can come from a setup QR code. The app never creates that client itself.
- **No push service.** Alerts come from periodic background checks, so nothing passes through a third party. Android may delay them beyond 15 minutes.
- **Quantities of finished work are never suggested.** The field starts empty, since a filled-in number is too easy to accept in a hurry.
- **White paper, like the desk.** Lists, documents and forms have no boxes around them. Space, thin lines and type do the grouping, so long documents stay calm.
- **Two places to start.** Home takes you somewhere, Work shows what needs doing. One screen that did both was cluttered.
- **Little colour, each with one meaning.** The deep pine of the logo is for the top of Home, main buttons and a running job. Green words can be tapped. Status colours are the desk's own and are kept for statuses.
- **The logo is a stock bin.** Three candidates were drawn and compared. `design/logo/make.py` writes every version of it.
