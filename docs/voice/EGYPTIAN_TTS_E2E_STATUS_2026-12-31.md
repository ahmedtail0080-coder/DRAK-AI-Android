# Egyptian TTS end-to-end — status (2026-12-31)

Branch: `work/egyptian-tts-end-to-end-2026-12-31`
Head: `bf78db1`
Target: `drak-ai-continue` (not changed by this work; not merged)

**Status: not complete. No Egyptian speech has been verified by listening. Not ready to merge.**

## 1. CI

| Run | Head | Result | Notes |
|---|---|---|---|
| `53032725834` (DRAK AI build) | `38febe6` | failure | Two causes, fixed below |
| `53032725843` (emulator tests) | `38febe6` | success | |
| `53039023145` (DRAK AI build) | `173c1c0` | cancelled | superseded by `bf78db1` |
| `53039630566` (DRAK AI build) | `bf78db1` | **success** | all jobs except the gated GitHub Release publish (skipped by design) |
| `53039630725` (emulator tests) | `bf78db1` | success | |

Causes fixed in this branch:

1. `test_golden_stress.py` imported `onnxruntime` at module load. The CI step is stdlib-only. Fix: numpy, onnxruntime and scipy are now imported inside `main()`.
2. The ONNX-on-emulator job had no KVM step, so the emulator started with `-accel off` and never booted. Fix: same KVM step the other emulator jobs use.
3. The Gradle command was backslash-continued inside `script:`, which android-emulator-runner runs line by line, so Gradle received the task `\`. Fix: one bash line with `pipefail`.

## 2. Results that CI produced (from job logs)

- **Unit tests:** 531 tests, 529 passed, 0 failed, 2 skipped.
- **LLM tests:** 41 OK.
- **Dizione G2P:** `DizioneUnknownWordG2PTest` passes against the pinned Python vectors.
- **eSpeak JNI (arm64-v8a):** `libdrak_egyptian_espeak.so`, built as a separate artifact, not app-integrated. It is GPL-linked material and is not in the APK.
- **ONNX model on Android API 27 emulator (x86_64, Android 8.1.0):** `EgyptianOnnxModelSmokeTest` ran (`Starting 1 tests … Finished 1 tests`). The model SHA-256 matches. It loads and produces waveforms for both voices. Input is a **synthetic** sequence (BOS, /b/, /a/, EOS). This is a graph-boundary test, not Egyptian G2P.
- **Signed release APK:** `CERT_MATCH=OK`, package `com.drak.ai`, versionName `0.4.3`, minSdk 27. Published-artifact check: `PUBLISHED_ARTIFACT_VERIFIED=OK cert=cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23 versionName=0.4.3 apk_sha256=3277185b196ab452a855626b3df919f8e06a5b1709b0c20327c65ca99e4c1f61`.
- **Install and upgrade on API 27 emulator:** success.

## 3. Artifacts (digests as printed in download logs)

These artifacts exist on run `53039630566` / `53032725834`. I could **not** download their contents from this environment: the storage host returns HTTP 403, and the proxy does not allow testing other hosts. The digests below are the ones the download steps printed. They are not verified against the files.

| Artifact | Size (bytes) | Expected digest (from log) |
|---|---:|---|
| `dizione-english-g2p-portable` | 1,704,487 | sha256:7c8a9506cbe4758c677e410ae7a2336d06db47e880a6701f49aacd8ee40010a4 |
| `egyptian-tts-onnx-verified` | 24,941,718 | sha256:d5d6b39acd24bf26297c14f1d94f053a369354d815308a81885b892a96b291b0 |
| `drakai-release-apk` (bf78db1) | 69,475,057 | sha256:5e1716bc9dd4dd7ed32183f6dcdf580d80bdfc328f953a3a0502f80785cdbc06 |
| `egyptian-espeak-jni-arm64` | 70,352,072 | (uploaded; digest in run log) |
| `egyptian-tts-reference-source` | 56,074,709 | 59 files from `oddadmix/tiny-voca-neural-egyptian-code-switching` @ `608ae27657690b44f18559a44f68b743e7c5604e`; per-file SHA-256 printed in the job log |
| `egyptian-tts-reference-golden` | 14,308 | shape-only baseline (`…_SHAPE_ONLY.json`); not the owner's three-sentence output |

The ONNX file itself was SHA-256 checked in CI: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`.

## 4. APK size — needs owner decision

The release APK grew from about 8.7 MB to **69.5 MB**. The cause is the dependency `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (added in commit `be715ef` on the voice branch). It bundles native libraries for several ABIs.

Options (owner decides):

- Keep it as is. The app is much heavier than the "light app" requirement.
- Limit ABIs to `arm64-v8a`. This suits the OPPO A3s (Snapdragon 450, arm64), but it breaks the x86_64 emulator tests, which need native libraries too.
- Use a smaller ONNX Runtime build. The Android package options need checking.

I have not changed this.

## 5. Not done

- **Frontend parity for the three owner sentences.** The Arabic G2P needs the Cairene eSpeak-arz voice run on the x86 CI runner, which this workflow does not do. Egyptian and English token IDs for the three sentences have not been generated, and nothing has been guessed.
- **GPL decision.** The eSpeak package is built separately, but the separate optional download, its source offer, and its licence review are not implemented.
- **ReplySpeaker integration.** Not started. No AudioTrack playback path, no cancel or stop path, and no model download flow on device.
- **Animation sync with `CoreState.SPEAKING`.** Not started.
- **API 29 and 34 tests for the Egyptian voice.** Not written.
- **Listening review.** Nobody has listened to a Dahrooga sample.
- **OPPO A3s hardware test.** Not run. Emulator results do not predict device behaviour.
- **Release publish and PR merge.** Not done. Publish is gated; merge needs owner approval after the gates pass.

## Update 2027-01-01 — evidence on branch `work/egyptian-tts-end-to-end-2026-12-31` (head `9e7faa4`)

Everything below is from CI logs. Nothing was run on the owner's phone or on any ARM64 device.

### What now exists
- Owner-sentence reference (OWN01–OWN03, lexicon on/off): pinned frontend + ONNX on CI. OWN01 126 tokens, OWN02 99 tokens, OWN03 64 tokens. The model SHA check passed.
- Kotlin frontend parity: `EgyptianOwnerSentenceParityTest` matches OWN01 and OWN02 exactly (symbols, token IDs, stress IDs). OWN03 is `Unsupported`, because the English Dizione path is not ported to Android yet.
- `EgyptianAudioPlayer` (AudioTrack, float PCM, API 26+ builder) and `EgyptianTtsEngine` (a `TtsEngine`). The engine reports ready only when a real Arabic G2P and the model are present. The current build has no Arabic G2P, so it never speaks and never claims Egyptian.
- Instrumented `EgyptianTtsEngineInstrumentedTest` (two tests). Its playback test runs OWN01 through the Kotlin frontend, ONNX, AudioTrack, and `onStart`/`onDone`. It fails if the model asset is missing; it does not skip.
- CI runs the new class only in the dedicated ONNX API 27 job. The general emulator workflow excludes it with `notClass`, because it has no model.

### CI evidence (commit `9e7faa4`, push run `53049215642`)
| Check | Result |
|---|---|
| build (unit tests, Kotlin compile) | success |
| Run pinned Egyptian ONNX model on Android API 27 | success — `Starting 3 tests`, `(0 skipped) (0 failed)`, includes the playback test |
| Verify Kotlin Dizione G2P against pinned vectors | success |
| apk (release arm64-v8a) | success — `ZIPALIGN=OK`, `APK_ABIS=arm64-v8a`, `CERT_MATCH=OK` (cert `cee0b95e…`) |
| x86_64 DEBUG smoke, API 27 (debug APK, not release) | success — `X86_SMOKE_RESULT=PASS` |
| RELEASE arm64-v8a install + upgrade, API 27 | **failure by design (blocker)**: `ARM64_EMULATOR_BLOCKED` — no Android emulator package for the ubuntu-24.04-arm runner and no `/dev/kvm`. **Not tested.** |
| publish GitHub Release | skipped (gated; requires the arm64 install test and owner approval) |
| emulator tests API 29 / 27 / 34 (general) | success — API 29: 144 tests, 142 passed, 0 failed, 2 skipped (pre-existing) |

Release APK for `9e7faa4`: `DRAKAI-release-9e7faa4.apk`, **45,926,411 bytes**, SHA-256 `c646e6e359ccbce1162d0ab531e11328187ea2dbe129396e79dbbe87bb8d6d9c`.

**Correction:** earlier notes said "23,242,261 bytes". That number was not a measured release APK. The release APK has been 45.9 MB since `b9b3654` (45,910,027 bytes). The arm64-only exclusion is in effect, but the 46 MB composition is not yet broken down. The next step is to list the APK entries by size.

### Still not done
1. **Release install test on ARM64.** There is no ARM64 emulator on the available runners. The owner's physical ARM64 phone (OPPO A3s, Android 8.1) is the only real option. Until that is tested, the release is not install-verified on the target.
2. **Audible Egyptian speech inside the app.** Not possible yet: no on-device Arabic G2P. The GPL eSpeak-NG path must stay out of the APK and be a separate optional process with source and notices, pending licence review. Nothing in this branch changes that.
3. **ReplySpeaker wiring.** Not wired. The engine is never ready in this build, so wiring it would be dead code that cannot be checked on a device.
4. **English path (OWN03).** Dizione G2P is not ported to Android.
5. **Audio content.** The playback test confirms the path completes. It does not check that the samples are non-silent or intelligible. The Python reference job checks non-silence for the WAVs it writes. Nobody has listened to the output.

### Completion (honest estimate)
- Frontend (text → phones, Arabic on-device): ~45% — the Kotlin frontend matches the reference for OWN01/OWN02, but the Arabic IPA stage is not on the device.
- ONNX engine on device: ~70% — loads, runs, and feeds playback on API 27 emulator. Not verified on hardware.
- ReplySpeaker integration: ~15% — engine implements the seam; no factory wiring.
- Complete Egyptian TTS audible in the app: ~25%.

PR #30 stays a draft. Nothing is merged and no Release is published.

## Update 2027-01-01 (session 2): companion G2P on the API 27 emulator, real-audio checks, gated wiring

Everything below is from CI logs. Nothing was run on the owner's OPPO A3s or any ARM64 device.

### Commits on `work/egyptian-tts-end-to-end-2026-12-31`
| Commit | What |
|---|---|
| `b1afc99` | raw eSpeak vs reference comparison (`tools/egyptian_tts/espeak_raw_compare.py`) |
| `08159c7` | Kotlin port of the reference Arabic word post-processing + `elide_article`; 10/10 owner runs exact |
| `1b40bc3` … `a2fe0b2` | separate eSpeak companion APK (`com.drak.ai.espeak`, own process, signature permission), IPC test |
| `2a55ee0` | `EgyptianAudioPlayer` (AudioTrack) and `EgyptianTtsEngine` (a `TtsEngine`) |
| `1ad7c52` | `EgyptianTtsEngine.synthesize` (testable, explicit `Failed` reason); real-audio device test |
| `fe98365`, `d965f09`, `5559ddc`, `7f6eff3` | CI: WAV output path fixes (see below) |
| `12a334b` | gated wiring: `EgyptianVoiceRoute`, `LazyCompanionArabicG2p`, model SHA check, `TtsEvents.onFailure` |

### CI evidence
| Run | Commit | Result |
|---|---|---|
| `53079972505` | `7f6eff3` | ONNX API 27 job: **7 tests, 0 failed, 0 skipped**; WAV pulled: `dahrooga-own01-male-companion.wav` 416,812 bytes (44-byte header + 208,384 samples = reference count); `egyptian-wav-samples` artifact uploaded |
| `53080878414` | `12a334b` | build: **unit tests 541 total, 539 passed, 0 failed, 2 skipped** (the 2 skips are pre-existing); ONNX API 27 job: success |
| `53080878414` | `12a334b` | apk (release arm64-v8a, built from merge commit `008b49a`): `ZIPALIGN=OK`, `APK_ABIS=arm64-v8a`, `CERT_MATCH=OK` (`cee0b95e…`), signature v2 verified, **45,942,831 bytes**, SHA-256 `942bb0d4c56021ec4f25b6b591dbab8d1927797d6d0f7983bc32e150b3ac769c` |

The ONNX API 27 job uses the x86_64 companion build on the emulator, not the arm64 binary on a device.

### What the device-side real-audio test checks (`EgyptianRealAudioTest`)
OWN01 through companion G2P → Kotlin post-processing → Egyptian frontend → ONNX (male, voice 0) → PCM, then compared with the pinned reference statistics:
- 24 kHz; all samples finite; peak < 1.0 (no clipping); peak > 0.05 and RMS > 0.01 (not silent); more than 1000 distinct values (not constant);
- length within 1% of the reference (208,384 samples); peak and RMS within 10% of the reference (peak 0.3005, RMS 0.0364).

Passing these proves the waveform is non-silent and close to the reference statistics. It does **not** prove the speech is intelligible or pleasant. Nobody has listened to it yet.

A second test speaks OWN01 through `EgyptianTtsEngine.speak` and waits for `onStart` and `onDone` through AudioTrack.

### Listening
The WAV is in the `egyptian-wav-samples` artifact of run `53079972505` (GitHub Actions → artifacts). Inside it: `dahrooga-own01-male-companion.wav`, 24 kHz, mono, 16-bit, 8.68 s.

### Wiring (commit `12a334b`)
- `ReplySpeaker`'s default factory is now `EgyptianVoiceRoute.factory`. It uses the Egyptian engine only when the gate is open: the companion is installed with this app's signature, and the model is at `files/egyptian/tiny-voca-neural-egyptian-fp32.onnx` with the pinned size (27,285,164 bytes). The decision is a pure function, `EgyptianVoiceGate.decide`, with unit tests.
- The model's SHA-256 is checked before the first ONNX load. A mismatch is a `Failed`, never a fallback.
- The companion connects on the engine's worker thread (`LazyCompanionArabicG2p`) and is unbound on shutdown.
- A runtime failure calls `TtsEvents.onFailure`, which shows `تعذّر النطق: <reason>` in the status line. The engine never switches silently.
- The app does not download or ship the model. It must be placed in the app's private files directory. How it reaches the owner's phone is an open decision.

### Not done, and why
1. **OPPO A3s (Android 8.1, arm64) has not been tested.** The ARM64 emulator is unavailable on the runners, so the arm64 companion binary has never run on a device.
2. **Model delivery to the phone.** Not decided. The 27 MB model must not be in the APK, and the app does not download it.
3. **Companion distribution and licence.** The companion is GPL-3.0 and is signed only with the test key. Public distribution needs owner approval and a licence review. The release APK does not contain it.
4. **OWN03 (English, Dizione).** Not wired. `EgyptianSpeechPipeline` still reports it as Unsupported.
5. **Human listening.** Not done.
6. **Memory and time on the device.** Not measured on the OPPO. The emulator has not been used for these measurements either.
7. **Full Arabic frontend.** Only the owner-sentence path is proven. The reference's lexicon, gender, homograph, construct-state, numeral, walla, and epenthesis stages are not ported.

### Completion estimates (honest, per component)
- Arabic G2P on the API 27 emulator (owner sentences, via companion): ~70%. On the target device: 0% (untested).
- Kotlin frontend (owner sentences, OWN01/OWN02 token and stress IDs): ~80%. General Arabic text: ~40%.
- ONNX → PCM on the API 27 emulator (non-silent, reference-close): ~75%. On the device: 0%.
- AudioTrack playback and engine events on the emulator: ~70%. On the device: 0%.
- ReplySpeaker gated wiring (JVM gate test, CI green): ~70%. End-to-end on a device: 0%.
- English path (OWN03): ~5%.
- Audible, intelligible Egyptian speech in the app on the owner's phone: ~35%. The blockers are the OPPO test, model delivery, and the companion decision.

PR #30 stays a draft. Nothing is merged and no Release is published.
