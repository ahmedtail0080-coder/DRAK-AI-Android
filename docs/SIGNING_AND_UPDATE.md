# Signing and safe updates (debug / test APKs)

## What was wrong
`assembleDebug` signed every APK with the build machine's `~/.android/debug.keystore`. On GitHub Actions that file is created fresh for each run, so every APK had a different certificate. Android only updates an installed app if the new APK has the **same certificate**; otherwise it refuses (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) and the only way to install it is to uninstall first, which deletes the app's data.

## What it does now
- Gradle signs debug builds with the key in the environment variables `DRAKAI_TEST_KEYSTORE_PATH/PASSWORD`, `DRAKAI_TEST_KEY_ALIAS/PASSWORD`. Locally (without them) Gradle still uses the local debug key.
- The `apk` job of **DRAK AI build** exists only to deliver APKs. It needs the owner's persistent test key (GitHub Secrets) and the reference certificate digest (GitHub variable `DRAKAI_TEST_CERT_SHA256`). If either is missing it fails with `APK SIGNING BLOCKED` and produces nothing. A random key is never used for delivery.
- After building it runs `apksigner verify` on every APK and compares the signer certificate SHA-256 with the reference; a mismatch fails the job and nothing is uploaded. The artifact includes `SIGNER_CERT.txt` and `SHA256SUMS.txt`.
- The artifact also contains `DRAKAI-debug-test-package-<sha>.apk`: the same build with package `com.drak.ai.test`, which installs **next to** the real app and cannot touch its data.
- **DRAK AI signing self-test** workflow proves the mechanism with throw-away keys: same key → identical certificate in two consecutive builds; different key → different certificate; wrong reference → rejected; on an emulator, a same-certificate update keeps app data and a different-certificate update is refused.

## One-time setup (owner)
Use `tools/make-test-keystore.sh`. Run it yourself; it is never run for you. What it does and guarantees:
- `--check` first: verifies tools (`gh`, `keytool`, `openssl`, `base64`), that you are logged in to GitHub, that you are admin of the repository and can write secrets/variables, and whether a key already exists. Creates nothing.
- Creating: random password, 4096-bit key, keystore file mode 600, private temp dir mode 700, the password is passed to programs only through files/stdin (never as a command-line argument) and is never printed.
- It refuses to run if the secrets already exist. Replacing the key needs `--replace` **and** typing `REPLACE KEY`, because it makes every APK built with the old key un-updatable in place.
- Any upload failure removes what that run uploaded, so there is never a half-finished setup (the build then simply says BLOCKED).
- Afterwards **back up the keystore file outside the repository** (it cannot be recovered from GitHub).

### From the phone (Termux, Android 8.1+)
1. Install **Termux from F-Droid** (the Play Store build is outdated).
2. In Termux: `pkg update && pkg install gh openjdk-17 openssl-tool coreutils gawk curl`
3. Log in: `gh auth login` → GitHub.com → HTTPS → "Login with a web browser". It shows a one-time code and a link; open the link in the phone browser, enter the code, approve. (Use the repository owner's account.)
4. Get the script: `curl -fsSLO https://raw.githubusercontent.com/ahmedtail0080-coder/DRAK-AI-Android/drak-ai-continue/tools/make-test-keystore.sh`
5. Check first (creates nothing): `bash make-test-keystore.sh --check`
6. Create: `bash make-test-keystore.sh`
7. Back up the key: `termux-setup-storage` (allow), then `cp ~/drakai-test.jks ~/storage/shared/Download/drakai-test.jks` and move that file to a safe place (cloud/PC). Do not send it to anyone.
8. Tell Claude the setup is done. The build is then run, the certificate and both packages are verified, and only then is an APK delivered.
Do not paste any password, key or token into the chat or the repository.

### From a computer
Same: `gh auth login`, then `bash tools/make-test-keystore.sh --check`, then `bash tools/make-test-keystore.sh`, then back up `~/drakai-test.jks`.

After setup: push any commit or re-run **DRAK AI build**; the `apk` job builds, verifies and delivers. Build twice and compare `SIGNER_CERT.txt`: the digest must be identical and equal to the variable `DRAKAI_TEST_CERT_SHA256`.

## Which certificate is on the phone now?
Earlier APKs (`b089251`, `672cebb`, `8cf9531`) were signed with per-run random keys; those keys were never kept and cannot be recovered, so **none of them can be matched by a new key**. A new APK signed with the persistent key will therefore *not* update an app installed from one of those. This is a one-time break.

## Installing without touching your data
Do not uninstall the app you have now.
1. **Side-by-side (recommended first):** install `DRAKAI-debug-test-package-<sha>.apk` (package `com.drak.ai.test`). It is a separate app with its own empty data; test the new features there. Later updates of this test package keep its data (same key).
2. **Back up the real app's data:** in the installed app use الإعدادات/الأمان ← نسخ احتياطي and save the JSON file somewhere outside the app (Downloads, cloud). The backup contains conversations, projects/tasks/checkpoints, memory, meetings and usage records. **API keys are not in the backup** (they live in the Android Keystore): you will need to enter them again.
3. **Prove the backup restores:** in the test-package app, use استعادة with that file and check that your conversations/projects appear. Only if you are satisfied would you decide to move to the new package or to uninstall the old app; that is your decision and I do not do it for you. After the persistent key is in place, every later APK of either package updates in place and keeps data.
4. Workspace files you picked through the system file picker stay in their folders (they are not inside the app); you will have to grant the folder again in a new package.

## Checks to run once the key is set
- `apksigner verify --print-certs DRAKAI-debug-<sha>.apk` on your computer (build-tools) shows the same SHA-256 as `DRAKAI_TEST_CERT_SHA256`.
- Install build N, create a conversation, install build N+1 over it: the conversation is still there.
