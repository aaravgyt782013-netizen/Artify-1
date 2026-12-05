# Artify v5.3.2 — Final Signed Release ✅

**Download:** https://github.com/aaravgyt782013-netizen/Artify-1/releases/tag/v5.3.2

Built from main @ `9a8e2e551` (includes every step: rebrand, account tab, logins, daily yt-dlp ingest, compile fixes). Run: `Artify Release APKs` #47376258245 — all steps passed, including `apksigner` signature verification.

## APK files

| File | Size | Use |
|---|---|---|
| [Artify-v5.3.2-universal.apk](https://github.com/aaravgyt782013-netizen/Artify-1/releases/download/v5.3.2/Artify-v5.3.2-universal.apk) | 38.9 MB | **Recommended** — any Android 10+ phone |
| [Artify-v5.3.2-universal-uncompressed.apk](https://github.com/aaravgyt782013-netizen/Artify-1/releases/download/v5.3.2/Artify-v5.3.2-universal-uncompressed.apk) | 118 MB | Same app, no code shrinking (easier debugging) |
| [Artify-v5.3.2-android7.apk](https://github.com/aaravgyt782013-netizen/Artify-1/releases/download/v5.3.2/Artify-v5.3.2-android7.apk) | 28.9 MB | Devices down to Android 7 (API 24) |
| [Artify-v5.3.2-vivo-origin.apk](https://github.com/aaravgyt782013-netizen/Artify-1/releases/download/v5.3.2/Artify-v5.3.2-vivo-origin.apk) | 38.9 MB | vivo OriginOS music-widget integration |
| [SHA256SUMS.txt](https://github.com/aaravgyt782013-netizen/Artify-1/releases/download/v5.3.2/SHA256SUMS.txt) | — | Checksums for all four APKs |

All four are signed with the **same Artify release key** — they install over each other without uninstalling.

## Install notes

- **Recommended:** `Artify-v5.3.2-universal.apk`.
- If you installed the **debug test APK** (`apk-test-9`) earlier: uninstall it first — Android refuses an update whose signing key changed.
- The package id is now `com.artifyws.app`, so Artify installs **alongside** the old LastWave/v5.3.1 app rather than replacing it.
- First launch: Settings → Account → sign in with **Discord**, **Email (6-digit code via Resend)**, or connect **YouTube Music**. Your profile (name, bio, photo) comes from the provider and is editable.
- The **New on Artify** shelf fills up automatically each day from the yt-dlp ingest workflow.

## Remaining items (say "continue")

1. **Step 8 — website fixes** (add-only, no backend/UI/feature removals).
2. **Restore CI triggers** — `build.yml` / `android-auto.yml` are currently manual-dispatch only; re-enable push/PR triggers via a small PR.
3. **Discord login one-time setup (you):** add redirect URI
   `https://artify-auth-api-git-main-chawal.vercel.app/api/auth/discord/callback`
   in the Discord Developer Portal → your app → OAuth2 → Redirects.
