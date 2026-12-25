# Screen sharing (MediaProjection) — what is proven and what is not

Legend: **JVM** = unit test (`ScreenShareControllerTest`, `ScreenShareLifecycleTest`, `FrameBudgetTest`); **EMU** = instrumented test on API 27/29/34 emulators (`ScreenShareUiTest`, `ScreenShareManifestTest`); **DEVICE** = cannot be proven without a real phone and a human tapping the system dialog.

| # | Requirement | Evidence | Status |
|---|---|---|---|
| 1 | State survives switching between all tabs | EMU: banner checked on 8 tabs | tested (emulator) |
| 2 | Banner visible for the whole session | EMU + JVM `mustShowIndicator` | tested (emulator) |
| 3 | Rotation / orientation change | JVM: `needsResize`, memory bound; EMU: activity recreate keeps state; service resizes the VirtualDisplay + recreates ImageReader in `onConfigurationChanged` | logic tested; real VirtualDisplay resize = DEVICE |
| 4 | No second session while active | JVM all states; EMU; service ignores a second START | tested |
| 5 | Background / return | EMU `moveToState(CREATED→RESUMED)` | tested (emulator) |
| 6 | Stop from the Android notification | EMU: the same `stopIntent` the notification action fires settles the controller (found and fixed a bug: controller could stay "stopping"). The notification itself being shown/tapped = DEVICE | partly |
| 7 | Stop from inside the app | EMU through the real service | tested (emulator) |
| 8 | Cancelling the consent dialog never starts the service | JVM | tested; the real dialog = DEVICE |
| 9 | Permission denial / revocation | JVM (denial, system stop mid-session blocks frames); real revocation = DEVICE |partly |
| 10 | Android kills the service | JVM (`SERVICE_ENDED`), `onDestroy` → `end()`; a real kill = DEVICE | partly |
| 11 | VirtualDisplay / ImageReader / projection released | single idempotent `end()` path reviewed; no JVM/EMU test can create a real projection | code-reviewed, DEVICE to prove |
| 12 | Image retention | newest frame held in memory only, closed on stop/rotation; JPEG only on user tap; no file writes (JVM source guard on the package) | by design + guard test |
| 13 | Frame never sent without consent | JVM guard: the screen package has no network/provider reference and nothing outside `ui/` starts the service; the only sink is the pending image, sending needs the confirm dialog in Files | tested (structural) |
| 14 | No duplicate notifications / phantom banner | one fixed notification id; every end path settles the controller (fixed bug above) | tested (logic) |

API 34 rules respected: foreground service type `mediaProjection` declared in the manifest and passed to `startForeground`; permission `FOREGROUND_SERVICE_MEDIA_PROJECTION`; callback registered **before** `createVirtualDisplay`; one consent token per session (never reused). Known residual risk: on API 34, if `startForeground` throws (e.g. missing consent), the system may report `ForegroundServiceDidNotStartInTime`; this is unreachable through the UI because the service is only started right after a granted consent, and is not testable without a real projection.

Nothing here has been run on an OPPO A3s or any physical device.
