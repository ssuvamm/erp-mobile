# Android releases

Pull requests and pushes to `main` run Rust tests, build the arm64 native library, and build and unit-test both debug flavors. This needs no signing secrets. A `v*` tag also validates the version. Signing and publication each require a separate opt-in. The workflow never submits anything to Google Play.

## Set up the keys once

The short way, on your own computer with JDK 17, Rust and a signed-in GitHub CLI:

```bash
bash scripts/setup-signing.sh
```

It creates the keys in `~/erp-mobile-release`, stores them as Actions secrets of your repository, and shows none of them. **Back that folder up.** Whoever loses it can never update an installed app again. It also turns on signing and publishing for `v*` tags. The rest of this section does the same by hand.

1. Protect `main` and restrict creation, edits and deletion of `v*` tags to trusted release owners in GitHub rulesets. Review changes to workflows and build code before tagging. Anyone who can change trusted workflows can use repository secrets.
2. Use a secure machine with JDK 17, stable Rust and Bash. Run the commands below from the repository root. For an existing app, **reuse** the original Android signing key and update key. For a new app, choose strong passwords when prompted. Keep offline backups of the keystore, alias, passwords, Ed25519 secret and public key. Store them outside the checkout.

```bash
umask 077
keys="$HOME/erp-mobile-release"
mkdir -p "$keys"
keytool -genkeypair -keystore "$keys/release.jks" -storetype JKS \
  -alias erp-mobile -keyalg RSA -keysize 4096 -validity 10000
cargo run --locked -p erp-core --bin manifest -- keygen "$keys/update.secret" > "$keys/update.public"
```

The manifest tool refuses to overwrite the secret. Keep the public file too. The two files contain standard base64 for the raw 32-byte keys. The secret signs release metadata and the public key is embedded in the APK. Android checks the separate APK signing identity. Changing either identity without a migration breaks updates for existing installations.

3. In `ssuvamm/erp-mobile`, open **Settings → Secrets and variables → Actions**. Create the following repository entries. You can also run these commands with GitHub CLI authenticated as the owner. The two password prompts accept the keystore password and private-key password respectively.

```bash
repo=ssuvamm/erp-mobile
base64 < "$keys/release.jks" | tr -d '\r\n' | gh secret set KEYSTORE_BASE64 -R "$repo"
gh secret set KEYSTORE_PASSWORD -R "$repo"
gh secret set KEY_ALIAS -R "$repo" --body erp-mobile
gh secret set KEY_PASSWORD -R "$repo"
gh secret set UPDATE_SIGNING_KEY -R "$repo" < "$keys/update.secret"
gh variable set UPDATE_KEY -R "$repo" --body "$(cat "$keys/update.public")"
gh variable set MIN_VERSION_CODE -R "$repo" --body 0
gh variable set RELEASE_ENABLED -R "$repo" --body true
gh variable set PUBLISH_RELEASES -R "$repo" --body false
```

4. Ensure the GitHub release assets will be **publicly readable** before enabling publishing. The app makes anonymous HTTPS requests. A private repository needs a public distribution endpoint and corresponding changes to both workflow URLs before shipping the first build. Never embed a GitHub token in the app.

## Cut a release

1. Choose a strictly increasing stable version. For example, `v1.4.2` produces version name `1.4.2` and code `10402`. The formula is `major × 10000 + minor × 100 + patch`. Minor and patch must each be below 100, major below 200000, and the code positive. Use canonical decimal components without leading zeros or suffixes. Check locally with `cargo run --locked -p erp-core --bin manifest -- code 1.4.2`.
2. Commit plain UTF-8 release notes in `docs/releases/1.4.2.txt` with the changes users will see under **What’s new**. The release page shows the matching section of `CHANGES.md`, so write that too. Without the notes file the release stops. Keep the entire serialized manifest within 64 KiB.
3. Leave `MIN_VERSION_CODE=0` for optional updates. To require an upgrade for older builds, set it to the lowest allowed numeric code, at most the new release code. Test the new APK on a real device before enforcing a minimum. The gate also applies offline once a required update has been verified.
4. Tag a reviewed commit and push the specific tag. Allow one release at a time. Never publish an older tag as latest.

```bash
git tag -a v1.4.2 -m "ERP Mobile 1.4.2"
git push origin refs/tags/v1.4.2
```

5. Download **signed-android** from the Android Actions run. Inspect the APK certificate fingerprint printed in the log against `keytool -list -v -keystore "$keys/release.jks" -alias erp-mobile`. Smoke-test the APK on arm64 Android 8 or later. The Play bundle is `erp-mobile.aab`. Upload it manually to the correct Play Console track using the registered upload key. Play builds rely on Google Play for updates and omit the install permission.
6. With `PUBLISH_RELEASES=false`, the workflow stops at the artifact. To publish the reviewed artifact manually, extract it, open a shell in that directory and run the following command. For automatic publication on future tags, set the repository variable `PUBLISH_RELEASES=true` and allow the publish job to use `contents: write`. Choose one publication method per tag.

```bash
gh release create v1.4.2 --repo ssuvamm/erp-mobile --verify-tag --latest \
  --title "ERP Mobile v1.4.2" --notes-file release.md \
  erp-mobile.apk SHA256SUMS manifest.json manifest.json.sig
```

## Verify distribution and recovery

The sideload build checks `https://github.com/ssuvamm/erp-mobile/releases/latest/download/manifest.json` and the same address with `.sig` appended. The detached Ed25519 signature covers the exact UTF-8 bytes. Upload the original files together without formatting, line-ending conversion or re-signing the APK. The signed APK URL points to the specific tag. The app checks on launch at most once per day after a successful check. A manual check bypasses the interval.

Test an older signed sideload build against the published release. Confirm the notes match, tap **Download**, then **Install**. If Android opens the permission screen, allow installs from ERP Mobile, return and tap **Install** again. The app checks size, SHA-256, package ID, newer version code, version name and current signing certificate set before offering installation. Android asks for confirmation. A debug build has a different package and signing identity.

For a required update, cancelling the installer must leave the gate in place. If a release is faulty, publish a higher version containing the fix or reverted code with the same keys. Adjust the minimum as needed. **Check again** fetches the replacement even while the gate is active. An unavailable or invalid feed cannot remove a previously verified requirement.
