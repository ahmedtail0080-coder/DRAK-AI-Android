> **SUPERSEDED (2027-01-02).** The attestation, speaker and Masri statements in this file are withdrawn.
> See `handoff/CORRECTION_SOURCE_AND_SPEAKER_2027-01-02.md`. The text below is kept for the record.

# Owner recording intake, batch 1 — handoff (2027-01-01)

Branch: `work/egyptian-tts-end-to-end-2026-12-31`. Draft PR #30 stays Draft. `main`, `drak-ai-continue` and other people's branches untouched. No Android/Kotlin app code changed by this work.

## Commits (this session)

| Commit | Contents |
|---|---|
| `063a875` | Kotlin differential oracle (`kotlin_oracle.py`, `kotlin_oracle/DiffHarness.kt`) and `test_frontend_kotlin_differential.py`. The Python reference mirrors upstream guards from `a5f99e8`. |
| `4959c65` | `owner_intake.py` (probe / convert / build) and `test_owner_intake.py`. Stereo and container come from the private probe report. |
| `1a48f20` | Public-safe batch-1 summary `docs/voice/OWNER_INTAKE_BATCH1_SUMMARY_2027-01-01.json`. |

Base before this session: `37c4e11` (pushed by another contributor, 37 commits including Android Dizione and guard work; I did not author or modify them). My uncommitted one-line regex fix in `frontend_parity.py` was dropped because upstream `cd9b1d2` already contains the identical fix.

## Test evidence

- Command: `python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py'` from repo root.
- Result: **202 tests, OK, 1 skipped**. The skip is `test_onnx_graph_summary` (needs a local `DRAK_ONNX_MODEL`).
- Kotlin differential tests run against the real Kotlin code (compiled with the bundled Kotlin 2.0.21 compiler), not skipped. They cover inventory IDs, 2000 normalize/split/runs cases, 2000 IPA cases and 1200 full `prepare()` cases including error reasons.
- One real divergence was found and fixed: upstream Kotlin rejects empty G2P output before `assemble()`. The Python reference lacked that guard and threw instead.

## Intake result (batch 1, nine attachments)

Every number below is from a metadata or signal check. None of it comes from listening.

- Container: MP3, 48 kHz, 2 channels, 320 kbps. All nine are dual-mono (L/R identical, max difference 0).
- Durations 5.6–13.4 s. Validator on the 24 kHz mono s16 derivatives: 9/9 pass.
- Levels: peak −6.9 to −16.0 dBFS, no clipped samples, DC offset < 0.001.
- Trailing silence is 0.0 s on every clip, so clips end abruptly. Flagged for review.
- Noise floor (10th percentile of 20 ms RMS) −38.6 to −48.2 dBFS, which is relatively high.
- Five durations (5.568, 8.400, 9.648, 13.200, 13.392 s) match earlier clips listed in `OWNER_RECORDING_INTAKE_2027-01-01.md`. Identity is **not** verified; the owner must confirm.
- Dataset gate: **0 of 9 training-eligible**. Reasons: transcript missing (9), licence missing (9), consent reference missing (9). Adapter state: closed.

## Not done (and why)

- **Listening review:** not performed. No audio listening is available in this environment. Nothing here confirms pronunciation, content or noise quality.
- **Transcript-to-prompt mapping:** not performed. All transcripts are empty, and no clip is mapped to a prompt by guesswork.
- **Consent, licence, voice-cloning permission:** not filled. The template remains a template and no signature or permission was invented.
- **Training:** not started. The gate is closed. No GPU, paid compute or external speech API was used.
- **Checkpoint / PyTorch parity:** already completed upstream (see `docs/voice/EGYPTIAN_TRAINING_READINESS_2027-01-01.md`, CI run `53195028119`, artifact `18423213756`). Strict load and inference parity are proven. A compatible training recipe for the custom NeuralVocoder is **not** proven.

## Owner decisions needed

1. Listen to the nine derivatives (private folder) and confirm: content, speaker, clipping/noise, and whether the trailing cut is acceptable.
2. Confirm whether the five matching durations are the same recordings as the earlier ChatGPT clips.
3. Provide transcripts and the prompt assignment per clip, verified by listening.
4. Complete consent and licence documentation. Decide whether voice-cloning use is permitted; the template default is "not permitted".
5. Approve or refuse ASR for draft transcripts. No ASR model has been approved.

## Next concrete blocker

Owner listening verification plus transcripts and consent for batch 1. Without these, the gate stays closed. In parallel, a pinned training recipe compatible with the custom `NeuralVocoder` must still be identified before any fine-tuning.

## CI runs for `1a48f20`

Run IDs at time of writing: build `53204089920`, `53204096064`; emulator tests `53204089902`, `53204096204`. Final results are recorded in the session report, not in this file, to avoid a circular SHA reference.
