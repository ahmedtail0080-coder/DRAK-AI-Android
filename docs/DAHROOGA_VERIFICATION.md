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
