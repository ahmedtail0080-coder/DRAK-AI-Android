# Signing and safe updates (debug / test APKs)

## What was wrong
`assembleDebug` signed every APK with the build machine's `~/.android/debug.keystore`. On GitHub Actions that file is created fresh for each run, so every APK had a different certificate. Android only updates an installed app if the new APK has the **same certificate**; otherwise it refuses (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) and the only way to install it is to uninstall first, which deletes the app's data.

## What it does now
- Gradle signs debug builds with the key in the environment variables `DRAKAI_TEST_KEYSTORE_PATH/PASSWORD`, `DRAKAI_TEST_KEY_ALIAS/PASSWORD`. Locally (without them) Gradle still uses the local debug key.
- The `apk` job of **DRAK AI build** exists only to deliver APKs. It needs the owner's persistent test key (GitHub Secrets) and the reference certificate digest (GitHub variable `DRAKAI_TEST_CERT_SHA256`). If either is missing it fails with `APK SIGNING BLOCKED` and produces nothing. A random key is never used for delivery.
- After building it runs `apksigner verify` on every APK and compares the signer certificate SHA-256 with the reference; a mismatch fails the job and nothing is uploaded. The artifact includes `SIGNER_CERT.txt` and `SHA256SUMS.txt`.
- The artifact also contains `DRAKAI-debug-test-package-<sha>.apk`: the same build with package `com.drak.ai.test`, which installs **next to** the real app and cannot touch its data.
- **DRAK AI signing self-test** workflow proves the mechanism with throw-away keys: same key → identical certificate in two consecutive builds; different key → different certificate; wrong reference → rejected; on an emulator, a same-certificate update keeps app data and a different-certificate update is refused.

## One-time setup (owner, on your own computer)
1. `gh auth login` (GitHub CLI), then from a clone: `bash tools/make-test-keystore.sh`
   It creates `~/drakai-test.jks`, stores the key and a random password in GitHub Secrets, and sets the public variable `DRAKAI_TEST_CERT_SHA256`. Nothing secret is printed or enters the repository or any chat.
2. **Back up `~/drakai-test.jks`** (external drive/password manager). If it is lost, later APKs can no longer update the installed app.
3. Push any commit (or re-run **DRAK AI build**): the `apk` job builds and verifies. Run it twice and compare `SIGNER_CERT.txt`: the digest must be identical to the variable.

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
