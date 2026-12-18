# Testing

Four environments are kept separate. A result from one is never reported as a result from another.

| Environment | What it proves | Used here |
|---|---|---|
| JVM unit tests | Pure logic | Yes (CI) |
| Local mock server (MockWebServer) | DRAK's request/response handling and logic | Yes (unit + instrumented) |
| Emulator API 27 / 29 / 34 | App behaviour on those Android versions in software | Yes (CI) |
| **Real API** | Vendor service works with the user's key | **No — never run** |
| **Real device (OPPO A3s)** | Performance, battery, audio, storage on the target phone | **No — never run** |

## Automated (GitHub Actions)

- `drakai-build.yml`: unit tests, lint (report only), `assembleDebug`, APK + `SHA256SUMS`.
- `drakai-emulator.yml`: instrumented tests on API 27, 29, 34 (x86_64 images).
- Last verified green run (commit `939a6a9`): build 49802213077, emulator 49802212951.
- **Counts read from JUnit XML** (`ci/test-counts.py`, printed in the job log and step summary): unit **146 passed / 0 failed / 0 skipped**; instrumented **61 passed / 0 failed / 0 skipped on each of API 27 (Android 8.1), API 29 (Android 10) and API 34 (Android 14)**.
- Meeting tests: `MeetingRunnerTest`, `MeetingCoordinatorTest`, `MeetingCostReportTest` (unit, fake repo + scripted providers — logic only) and `MeetingPersistenceTest` (instrumented, real SQLite).
- Not covered: Compose UI interaction tests for the Meetings screen; a true process kill; real providers; real device.
- Emulator performance numbers (cold start ≈0.5–0.8 s, PSS ≈48–105 MB) come from software-rendered emulators; they say nothing about the OPPO A3s.

## Manual plan for the real OPPO A3s (all items currently NOT DONE)

1. Install: download the APK from the Actions artifact, verify SHA-256 against `SHA256SUMS`, allow install from this source, install. Update over an existing install and confirm data remains.
2. Cold start: force-stop, tap the icon, time until the Core home is usable; expect the Core home, not chat.
3. Memory: after 10 minutes of use, `adb shell dumpsys meminfo com.drak.ai`; record PSS. Try Lite mode on/off.
4. Battery: 1 hour idle after use, `adb shell dumpsys batterystats` or Settings → Battery.
5. Voice: press 🎤, speak Egyptian Arabic, check transcription; deny the mic permission and confirm graceful text fallback; check TTS speaks Arabic or reports the missing engine.
6. Real provider: add a key in the Models tab, run "test connection", send a message.
7. Meeting: enable ≥2 providers and run a meeting; interrupt it; confirm a failing participant is shown as failed.
8. Files: pick a project folder; edit a file; create and restore a checkpoint.
9. Permissions: revoke each from system settings; confirm the app degrades without crashing.
10. Launcher: set DRAK as Home, then switch back to the original launcher; confirm no data loss.
11. Network loss: enable airplane mode, send a request, confirm it is recorded as waiting; restore network.
