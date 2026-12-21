# Decisions

- Android first. Minimum API 26 and arm64. One account, any HTTPS origin. Default site is editable. Lumevo branding uses a provisional geometric mark and green palette.
- Source and public release destination are ssuvamm/lumevo-erp-app. One integrated preview combines the planned milestones. There are no historical milestone releases.
- Kotlin Android Views with a Rust core via JNI. The native app module replaces src-tauri. See ADR-0001.
- The production site is read-only during development. The only approved setup record was created through Frappe's Create Document operation, OAuth Client **Lumevo ERP Mobile**, public ID `tkhc28a9bi`, scopes `openid all`, Authorization Code, redirect `in.lumevo.erp://oauth/callback`. The app requests `all` with PKCE. Check the record in Desk by searching OAuth Client. No automatic setup writes. Sites that do not support the custom redirect can use password and OTP.
- Session blobs are encrypted with a nonexportable Android Keystore key. WorkManager provides periodic local alerts without a push-service account. Android may delay its 15-minute period.
- User chose the existing server for read-only validation. No second server was deployed. No site account or production secrets are required for offline samples or automated local tests.
