# Dahrooga — verification record (Phase C)

Code commit under test: `2a58bbc` (branch `drak-ai-continue`). Build run 50689610820, emulator run 50689610821.

| Area | Evidence | Result |
|---|---|---|
| Expression mapping for every CoreState, hints never override real work | JVM `DahroogaTest` | Pass |
| LISTENING only from the dictation source; SPEAKING only from TTS/meeting | JVM source guards + CoreController test | Pass |
| Hints expire, welcome once per process | JVM (virtual time) | Pass |
| Local stop/silence/cancel/forget commands, long messages not hijacked | JVM | Pass |
| Charter review (consciousness, pressure, threats, refusing stop, unverified action claims, negation) | JVM | Pass |
| Persona prompt carries charter + Egyptian style + humor levels | JVM | Pass |
| Voice delivery classification | JVM | Pass |
| Charter applied to every agent reply, local commands before the agent, persona code cannot reach camera/screen/tools/settings | JVM structural guards | Pass |
| Face shown, kill switch swaps to DRAK Core face, survives recreate/background | EMU API 27/29/34 (`DahroogaUiTest`) | Pass (emulator) |
| Stop command works with no provider; forget deletes nothing | EMU, driven through the view model | Pass (emulator) |
| Persona never starts camera / screen share | EMU + JVM | Pass |
| Phase A/B regressions | full existing suites (screen share, vision) | Pass; API 29 and 34 skip 1 camera test (emulator camera cannot open) — Skipped, not counted as pass |

Not tested / pending: look and animation smoothness on OPPO A3s; frame rate, memory, battery; real Egyptian Arabic TTS voice and quality (depends on the engine installed); real speech recognition in Egyptian Arabic; microphone permission dialog flow (uses the existing dictation tests only); external voice provider (not implemented); conversation quality with real providers (no API keys used); typed-path UI test of the chat send button (made flaky by tab scrolling, replaced by view-model-driven tests — the send button itself is covered by earlier chat tests); the charter's pattern lists are heuristics, not a proof against every phrasing.


## Voice lifecycle tests (follow-up, code commit d0f779d)
Defects found while writing the tests and fixed with minimal changes (behavior changes are limited to these): (1) a late engine callback after stop() could set SPEAKING again, and the end of an old utterance could cut off a new one — callbacks are now matched to the current utterance id; (2) an engine that only matched the language (LANG_AVAILABLE) for ar-EG was labelled Egyptian — Egyptian now requires a country-level match; (3) with no Arabic voice, Arabic text could be sent to the device's default (non-Arabic) voice — now status is Unavailable and the reply stays text. Dictation moved from MainActivity into `voice/Dictation.kt` unchanged in behavior so it can be tested.

| Test | Evidence | Result |
|---|---|---|
| 1. Microphone denied: no recognizer launch, no LISTENING, Arabic explanation, text chat unaffected, later grant works | JVM (`VoiceLifecycleTest`, logic with fakes) | Pass. The real Android permission dialog is Not Tested. |
| 2. TTS: Egyptian / generic Arabic / language-only match / no Arabic / no engine / init failure / engine throws / incomplete data | JVM with a fake engine (Mock) | Pass. Real engines Not Tested; SpeakerTest on emulator checks the real engine status never crashes or sticks (Pass; the emulator image's voice is not evidence for a phone) |
| 3. No recognizer / launch failure / user cancel / blank result: state restored, Arabic message, no invented text | JVM (fake launcher) | Pass. A real missing recognizer on a device is Not Tested. |
| 4. Stop during speech: SPEAKING only on real onStart, stop() clears state, late callbacks ignored, stop-then-new-speech, old utterance can't end new, shutdown cleans up and is idempotent | JVM with a fake engine (Mock) | Pass |

CI on d0f779d: unit 305/305 (was 282); emulators API 27 103/103, API 29 102 pass + 1 skipped, API 34 102 pass + 1 skipped (camera test, emulator camera cannot open); lint 0 errors, 25 warnings, 17 info; OSV 105 artifacts, 0 vulns. Still Not Tested on a real OPPO A3s: Egyptian voice availability/quality, real recognizer, real permission dialog, battery/performance.
