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
Use `tools/make-test-keystore.sh`. Run it yourself; it is never run for you, and it has only been tested against a fake `gh` (automated tests, no real GitHub account), **never on real Termux or against the real repository**.
- `--check`: tools (`gh keytool openssl base64 tr awk mktemp chmod wc cut grep sed tar dirname head cat rm cmp`), GitHub login, admin permission, and the current state: **NONE** (ready), **PARTIAL** (lists present/missing names, exits with failure, changes nothing) or **COMPLETE** (already set; nothing to do). Creates nothing, prints no values.
- Create: random password, 4096-bit key, key file mode 600, private temp dir mode 700, passwords only through files/stdin (never command-line arguments), nothing secret is printed. It runs only when NOTHING is configured. If any secret or the variable already exists (even one), it stops without changing anything. **Replacing/rotating a key is disabled** (`--replace` refuses): `gh secret set` overwrites the old value and the old value could not be restored.
- Recovery bundle: before anything is uploaded the script asks you for a **recovery password** (12+ characters, different from everything else), creates `<key>-recovery.enc` (the keystore, store and key passwords, alias and certificate SHA-256 packed together and encrypted with AES-256-CBC, PBKDF2-SHA256, 600000 iterations), then decrypts it again and compares it to the key. If that fails nothing is uploaded. Limitation: this is password-based encryption plus an internal SHA-256 manifest, not authenticated encryption; a tampered or wrong-password bundle is rejected on restore, but keep the recovery password strong and private.
- If any upload fails, only the secrets this run created are deleted again and the local key and bundle are removed, so no half-finished setup remains (the build then says BLOCKED).
- Restore/verify on your own computer: `bash tools/make-test-keystore.sh --restore key-recovery.enc restored.jks` (asks for the recovery password, writes `restored.jks` and `restored.jks.credentials`, mode 600, refuses to overwrite, prints the certificate SHA-256).
- **Back up only the encrypted bundle** (to a PC, private cloud or password-manager attachment) and keep the recovery password separately. Do **not** copy the plain `.jks` to a shared folder such as Download; a `.jks` alone is not a complete backup (you also need its password).

### From the phone (Termux, Android 8.1+) — not yet tried on a real Termux
1. Install **Termux from F-Droid** (the Play Store build is outdated).
2. `pkg update && pkg install gh openjdk-17 openssl-tool coreutils gawk grep sed tar diffutils curl`
3. `gh auth login` → GitHub.com → HTTPS → "Login with a web browser" (code + link; use the repository owner's account).
4. `curl -fsSLO https://raw.githubusercontent.com/ahmedtail0080-coder/DRAK-AI-Android/drak-ai-continue/tools/make-test-keystore.sh`
5. `bash make-test-keystore.sh --check` (must say NONE / ready)
6. `bash make-test-keystore.sh` (you will type the recovery password twice; nothing is shown while typing)
7. Move `~/drakai-test-recovery.enc` somewhere safe outside the phone. Optionally delete the plain `~/drakai-test.jks` only after the bundle is safely stored and you have verified it with `--restore` on a computer.
8. Tell Claude the setup is complete. Do not paste passwords, keys or tokens anywhere.
If a command is missing or Termux behaves differently, send the error text (it contains no secrets) and the script will be adjusted.

### From a computer
`gh auth login`, `bash tools/make-test-keystore.sh --check`, `bash tools/make-test-keystore.sh`, then store the encrypted bundle and verify it with `--restore`.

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
