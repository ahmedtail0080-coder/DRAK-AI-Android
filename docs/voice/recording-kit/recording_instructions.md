# Recording instructions — Egyptian Arabic speech kit

This kit collects **human** speech only. Do not send synthetic or model-generated audio; it is rejected by the training gate.

Before you start, the speaker must have signed `consent_and_license_template.md` (owner's copy in private storage). No recording is used until that is done.

## 1. What to read

- Use `egyptian_recording_prompts.csv`. Each row is one sentence with a `prompt_id`.
- Read the sentence **exactly as written**, in Egyptian Arabic. Do not change the words to Modern Standard Arabic (فصحى), even if it looks "wrong" to you. If a word looks like a mistake, tell the reviewer in `reader_notes`; do not fix it.
- Read naturally, as you would speak to a friend or a phone assistant. Do not over-act.
- Keep the emotion and intonation marked in the row (`emotion`, `prosody_focus`): joy, surprise, sadness, question, neutral.
- For rows with `speaker_gender_form` = `m` or `f`, only read them if your gender matches the form. Do not read the other form.
- Rows that contain Latin letters are code-switching sentences. Read the Latin word as the Egyptian speakers normally say it.

## 2. Equipment and room

| Item | Requirement |
|---|---|
| Microphone | Any decent external or headset microphone. Record the model in the manifest (`mic_model`). A phone's built-in microphone is acceptable only if no better option exists. |
| Distance | 15–25 cm from the mouth, slightly off-axis (to the side of the mouth), to avoid plosive pops. Keep the distance the same within a session and record it (`distance_cm`). |
| Pop filter | Use one if available. |
| Room | Small, soft furnishings (curtains, carpet, cushions). No fans, air conditioners, TV, music, traffic, or other people talking. |
| Noise floor | Stop the session if you hear a background sound you cannot remove. |

## 3. Recording settings

- **Master recording:** 48 kHz or 44.1 kHz, 24-bit, mono. Keep the master file unchanged.
- **Training copy:** export to **16-bit PCM WAV, mono, 24,000 Hz**. The validator rejects non-16-bit audio, compressed audio (MP3, AAC, OGG, Opus), and files under 16 kHz. The training pipeline uses 24 kHz.
- Do not apply noise reduction, compression, EQ, auto-tune or any effect. If a preprocessing step is needed, it must be documented and applied by the owner.
- Keep the peak between about −12 dBFS and −3 dBFS. Never let the level clip (red on the meter).
- Leave about 0.3 s of silence at the start and end of each take.

## 4. Takes

- Record **one good take and one backup take** for each prompt where possible (`take` = 1 and 2).
- If you stumble, stop, and restart the sentence. Do not splice two takes together.
- Use `reader_notes` to mention a stumble, background noise, or a word you read differently from the text.

## 5. File naming

```
<speaker_id>_<prompt_id>_t<take>.wav
```

Examples: `SPK001_EG001_t1.wav`, `SPK001_EG001_t2.wav`

- Use only letters, digits, `_` and `.` in file names. No spaces, no Arabic letters in the file name.
- One sentence per file. Do not record several sentences in one file.

## 6. Manifest

For each file, add one row to a copy of `recording_manifest_template.csv` (keep the template unchanged). The eight required columns are:

`file, speaker_id, source_type, text, transcript_verified, license, consent, recording_group`

- `source_type` = `human_recording`
- `text` = the sentence exactly as it appears in the prompt CSV
- `transcript_verified` = `yes` **only after a native speaker has checked the audio against the text**; otherwise leave it empty or `no`
- `license` and `consent` = the reference from the signed form. Never `unknown`.
- `recording_group` = a short label for the session, e.g. `SESSION-2027-01-05`

Also fill the extra columns (`prompt_id`, `take`, `session_id`, `mic_model`, `distance_cm`, `room_note`, `sample_rate_hz`, `bit_depth`, `channels`, `recorded_at_local`, `reader_notes`).

## 7. Checks before sending files

1. Run the validator on every file: `python3 tools/egyptian_tts/dataset_wav.py <folder>`. Files with verdict `reject` must be re-recorded. Files with verdict `review` need a person to decide.
2. Run the manifest builder with your private metadata CSV (never commit it):
   `python3 tools/egyptian_tts/dataset_manifest.py --audio-dir <folder> --metadata <your_manifest.csv> --out <manifest.jsonl>`
   Only rows that pass every gate count as eligible.
3. Listen to each file once. If it does not match the text, mark it in `reader_notes`.

## 8. What not to send

- Do not commit audio, manifests that contain real names, or signed forms to the public GitHub repository.
- Do not send recordings of other people who have not signed a form.
- Do not upload the recordings to a paid transcription or voice service without owner approval.

## 9. Session log (optional)

| Date | Speaker code | Files | Sentences read | Problems |
|---|---|---|---|---|
| | | | | |
