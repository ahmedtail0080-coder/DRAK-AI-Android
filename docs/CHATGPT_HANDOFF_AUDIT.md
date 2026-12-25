# ChatGPT hand-off audit (2026-12-25)
ChatGPT wrote specifications/decisions only; it made no commits. This maps the 7 reported problems to the code at HEAD `52ba8a8` (commits after `d311bb1` were pushed by the owner's account: gaze tracking hosted at app root, lessons in backups, release-artifact workflow, CameraX shutdown fixes; CI green on `52ba8a8`).
| # | Reported problem | State at HEAD | Evidence / remaining gap |
|---|---|---|---|
| 1 | Dahrooga does not speak | Fixed in code: `voice/ReplySpeaker.kt` (`onRangeStart` mouth sync, silent-failure guard, spoken replies default ON when an Arabic voice is Ready) | Emulator/unit tests (`SpeakerTest`). Real Arabic TTS voice on the OPPO: NOT verified by me |
| 2 | Mic opens Google's UI | Fixed: in-app `SpeechRecognizer` dictation (`voice/Dictation.kt`, `ui/ListeningBar.kt`) | `ListeningBarUiTest`; owner reports the mic works on the phone. Egyptian-dialect accuracy NOT measured |
| 3 | Too many buttons | 5 sections + home screen, advanced options collapsed | `NavTest`, `HomeUiTest`. Button audit still ~218 controls, mostly NOT individually tested |
| 4 | No clear send button | Fixed: send guard (accepted/duplicate/blank), failed text restored | `ChatFlowUiTest` |
| 5 | Eyes blink but do not follow | Gaze drift + opt-in face tracking (`camera/GazeTracker.kt`, now hosted at app root, runs only beside a visible character) | Logic tested; real-phone tracking accuracy NOT TESTED |
| 6 | Dahrooga disappears in meetings | Fixed: shown in `MeetingScreen`; persona-flip stress test on API 27/29/34 | `DahroogaUiTest` (emulator) |
| 7 | Update button inert | Partial: `update/UpdateChecker.kt` reads GitHub Releases `latest`; no GitHub Release is published (publishing was forbidden), so it can only report "none found"; no in-app installer | Real update flow NOT tested; APKs are installed manually from Actions artifacts |
