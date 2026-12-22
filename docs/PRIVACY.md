# Privacy

The app has no ads, analytics or remote crash reporting. Its own network traffic goes to the ERP site you select and, when configured, the release URL and its HTTPS asset hosts. It uses Android’s browser for OAuth and Desk links. Your browser, chosen communication apps and file-sharing targets handle information you explicitly open or share with them.

Passwords are used for sign-in and are not saved. The app encrypts tokens, pending OAuth material and the boot summary under an Android Keystore key. Session credentials necessarily exist transiently in process memory. Business data, queued drafts and cached files are in app-private storage. SQLite documents are not separately encrypted. Use a secure device lock on phones with business data. Android backup is disabled. Signing out clears local account data, queued work and shared cache files. The site address and its public client ID are kept so signing in again is quick. It does not revoke a browser session or a server-side grant. Use Frappe to revoke those.

Camera access supports scanning and taking attachments. Location is requested for user-initiated location actions such as attendance. The app does not collect background location. WorkManager checks notifications and eligible drafts periodically. Alerts do not include document contents. The sample workshop is made up and never leaves the phone.
