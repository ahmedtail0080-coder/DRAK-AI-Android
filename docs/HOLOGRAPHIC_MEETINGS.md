# Holographic meeting stage

The structured meeting detail screen now has a low-cost holographic stage backed by the existing meeting engine.

## Evidence shown

- Dahrooga's existing CharacterFace is kept present in the structured meeting view. While the meeting is live, the face state is tied to the selected meeting; speech animation follows the device TTS engine callbacks.
- Each participant card reads its saved participant row and, while the meeting is running, the actual MeetingRunner state flow. Only engine states are displayed: waiting, thinking, completed, failed, unknown outcome, and skipped.
- The timeline merges stored transcript messages with meeting_calls ledger rows and sorts them by their recorded timestamps.
- Completed, failed, pending, and unknown provider requests remain distinct. An unknown outcome is never rendered as a successful response.
- The listen action uses the installed device TTS only. It does not invoke cloud TTS and is not described as the participant's original voice.

## Honest current limits

The current structured meeting connector calls AiProvider.reply and returns text. It does not deliver participant audio streams, image attachments, generated files, or tool-call events to MeetingRunner. The UI therefore states that these media are unavailable in this connector path rather than synthesizing fake cards, images, or voice identity. The legacy meeting voice path is separate.

No 3D engine, blur effect, particle system, background camera, or always-running animation was added. The face honors Lite mode and its own Activity lifecycle handling. This is intentional for API 27 devices with 2 GB RAM.

## Verification

HolographicMeetingStageTest validates the timeline ordering and labels for system messages, participant replies, and unknown provider-call outcomes. CI and device status must be added only after the relevant workflow has run.
