# Owner voice recording intake — 2027-01-01

## Purpose

This note records the current handoff state for the Egyptian DRAK TTS work. It contains **no audio, transcript, personal name, or audio fingerprint**. Raw voice recordings must remain in private storage and must not be committed to this repository, added to GitHub Actions artifacts, or attached to public issues/PRs.

## Repository state at handoff

- Repository: `ahmedtail0080-coder/DRAK-AI-Android`
- Work branch: `work/egyptian-tts-end-to-end-2026-12-31`
- Branch head when this note was prepared: `5d3395192dff6dd0930152c8b6358d7e2d83190b`
- Draft PR: [#30](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/pull/30)
- Base: `drak-ai-continue`
- PR is still open as **Draft**. It has not been merged. Do not merge it or change the base branch without the owner's approval.

## First private audio intake: technical facts only

The owner uploaded five short MP3 clips to the ChatGPT conversation on 2027-01-01. The original audio files are **not** stored in this repository and are not available to Claude merely by reading this document.

A local container-level metadata audit found:

| Clip order as uploaded | Duration |
|---|---:|
| 1 | 5.568 s |
| 2 | 13.392 s |
| 3 | 8.400 s |
| 4 | 13.200 s |
| 5 | 9.648 s |
| **Total** | **50.209 s** |

All five files are MP3, 48 kHz, 320 kbit/s, two-channel streams. The decoded left and right channels were sample-identical in each file, so they are dual-mono content stored as stereo. This is a container/stream audit only.

**Not verified:** exact spoken transcripts, correspondence between each clip and the prompt sentence, dialect/phoneme accuracy, room noise, intelligibility, expressive quality, speaker consistency by listening, or suitability for training. No human-audio eligibility row has been admitted. Do not describe these clips as approved training data.

The owner intends to continue supplying recordings of their own voice. The next nine files are expected to be attached directly by the owner in the Claude continuation conversation. Treat that set as a new private intake batch: inventory the exact attachments received; never assume a filename, transcript, order, or count that was not actually observed.

## Audio handling requirements

1. Keep all original audio files in private storage only. Do not commit, publish, or put raw clips into CI artifacts.
2. Preserve each original MP3 unchanged. Since MP3 is lossy, do not label it a lossless master recording.
3. For a dataset-ready derivative, follow the repository's existing validator contract: WAV, PCM signed 16-bit, mono, 24 kHz. Downmix the identical stereo channels and resample only once. Record the exact conversion command and tool version. Do not denoise, compress, pitch-shift, time-stretch, or apply effects to the source.
4. Use an opaque speaker ID such as `SPK001`; never place the speaker's legal name or direct identifying information in the repository.
5. Create a private intake manifest with file IDs, byte sizes, SHA-256, sample facts, transcript, transcript-review status, source type, speaker ID, and consent/licence references. Keep the manifest containing private file paths outside the public repository.
6. Verify every transcript against the actual recording. ASR may be used only as a draft aid; it is not transcript verification. Do not map clips to prompt rows by guesswork.
7. Run the existing validators and dataset gate; report exactly which rows pass, fail, or remain blocked, with reasons.

## Consent and voice-identity gate

The existing `docs/voice/recording-kit/consent_and_license_template.md` is still a **template**, not a completed agreement. Its own checklist says a recording is not training-eligible until the form, licence, transcript verification, and WAV validation are complete. It also currently defaults to **voice cloning not permitted** unless the owner explicitly changes that clause.

The owner has stated in chat that they intend to record their own voice for the DRAK TTS project. Do not treat that statement as a completed signed consent/licence record, do not fill legal fields on the owner's behalf, and do not assume permission for voice cloning, distribution, third-party sharing, or uses outside DRAK. Keep the new recordings in an intake/review state until the owner completes the applicable scope and documentation.

The source speaker is now the **owner's own voice**, not the previously discussed sister/volunteer. Do not add another speaker or substitute synthetic speech.

The desired final voice presentation (natural owner voice versus a transformed/feminine persona voice) has not been technically specified in this intake. Do not pitch-shift, gender-convert, or claim a feminine voice has been achieved. Preserve the actual source recordings and ask for owner approval before any identity/style transformation.

## Required continuation work

Continue from the current branch. First inspect the current code and latest CI; do not restart the implementation or rely on old status claims without checking them.

1. Inventory the nine audio attachments actually supplied in the Claude conversation. Report the exact count, names, formats, durations, sample rates, channels, bitrates, peak/RMS, clipping/silence results, and listening/transcript review separately. Preserve originals privately.
2. Determine whether the five earlier ChatGPT clips are available to the owner for separate private transfer. They are not in GitHub and must not be presumed accessible to Claude. Do not block the new nine-file intake on those five.
3. Create a reproducible, private intake/conversion workflow that uses the repository's existing `dataset_wav.py`, `dataset_manifest.py`, `dataset_split.py`, and `dataset_adapter.py`. Add tests for malformed metadata, wrong transcripts, duplicate audio, and eligibility blockers. Never weaken the eligibility gate to make rows pass.
4. Check consent/licence readiness and keep the training gate closed until the required owner documentation is complete. It is acceptable to run non-destructive file inspection and prepare local, untracked intake manifests before then; do not train, publish, distribute, or create a voice-clone model before the gate is satisfied.
5. Independently verify the actual pinned PyTorch checkpoint/source and the correct training implementation. The published ONNX graph is an inference artifact, not a differentiable trainer. Do not assume the generic Tiny-Voca trainer is compatible with the Egyptian NeuralVocoder checkpoint. Prove architecture/state-dict compatibility and numerical parity before any training plan.
6. No GPU, paid compute, external speech API, or new paid service without explicit owner approval. Prefer a bounded CPU feasibility/overfit experiment only after consent and training-code compatibility have been proved.
7. Keep the current Android app and APK unchanged in this stage. No premature model integration, no APK-size increase, no changes to unrelated app features.
8. Work in small commits on this same work branch, run focused tests and CI, update the handoff docs with exact commit IDs and results, and leave PR #30 in Draft. Do not merge to `drak-ai-continue`.

## Required final report from Claude

Report: (a) exact attachments inspected; (b) technical audio results; (c) transcript-to-file mapping and any unresolved rows; (d) consent/training eligibility count; (e) files and tests changed; (f) current branch/commit; (g) CI run links and pass/fail details; (h) the one concrete next blocker. Distinguish metadata checks from actual listening review and from a model-training result.
