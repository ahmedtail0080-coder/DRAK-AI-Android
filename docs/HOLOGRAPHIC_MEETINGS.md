# Holographic meeting stage

The structured meeting detail screen now has a low-cost holographic stage backed by the existing meeting engine.

## Evidence shown

- Dahrooga's existing CharacterFace is kept present in the structured meeting view. While the meeting is live, the face state is tied to the selected meeting; speech animation follows the device TTS engine callbacks.
- Each participant card reads its saved participant row and, while the meeting is running, the actual MeetingRunner state flow. Only engine states are displayed: waiting, thinking, completed, failed, unknown outcome, and skipped.
- The timeline merges stored transcript messages with meeting_calls ledger rows and sorts them by their recorded timestamps.
- Completed, failed, pending, and unknown provider requests remain distinct. An unknown outcome is never rendered as a successful response.
- The listen action uses the installed device TTS only. It does not invoke cloud TTS and is not described as the participant's original voice.

## Live-room attachments

The interactive meeting room can attach one user-selected image or one locally extracted document (or both together):
- Images are re-encoded/downscaled by ImagePrep (JPEG, max 1024 px, EXIF/GPS removed). Before sending, the owner sees the preview, the exact selected provider destinations, and a separate consent dialog. Only enabled participants whose provider declares image capability receive the image.
- Documents are opened with Android's document picker and extracted locally through FileExtract (TXT/MD, CSV, JSON, DOCX, XLSX, and best-effort PDF). Raw files are never uploaded; only bounded extracted text (up to 20,000 characters from an input no larger than 8 MB) is sent after explicit consent. The confirmation shows the file name, extraction note, truncation warning, and a text excerpt.
- Image/document bytes and extracted document text live only in the in-memory meeting message. SQLite stores the ordinary manager message text, not attachment payloads. The transient attachment fields are cleared when the round finishes or is interrupted.
- The confirmation warns that content leaves the phone for the named provider servers and may be subject to their retention policies. No attachment is sent automatically.

PDF extraction is best-effort. Encrypted PDFs, scans, object streams, embedded/CID fonts (often used by Arabic PDFs), and unusual encodings may be unreadable or incomplete. The UI displays the extractor's note/truncated flag; it must not claim that the document was fully read when it was not. Audio-file transcription is not part of this attachment path.

## Honest current limits

The structured meeting history connector still calls AiProvider.reply and returns text; it does not transport original participant audio streams, generated files, or tool-call events into MeetingRunner. The live-room image/document attachment feature is a separate owner-confirmed path, not proof of original participant voice or a full multimodal meeting transport.

No 3D engine, blur effect, particle system, background camera, or always-running animation was added. The face honors Lite mode and its own Activity lifecycle handling. This is intentional for API 27 devices with 2 GB RAM.

## Verification

HolographicMeetingStageTest validates the timeline ordering and labels for system messages, participant replies, and unknown provider-call outcomes. CI and device status must be added only after the relevant workflow has run.
