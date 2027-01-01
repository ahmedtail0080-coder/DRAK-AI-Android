> **SUPERSEDED (2027-01-02).** The attestation, speaker and Masri statements in this file are withdrawn.
> See `handoff/CORRECTION_SOURCE_AND_SPEAKER_2027-01-02.md`. The text below is kept for the record.

# Owner attestation, duplicate check, Masri decision, architecture check (2027-01-02)

Branch: `work/egyptian-tts-end-to-end-2026-12-31`. Last known base: `83119b1`. No force push. No Android changes.

## 1. Owner attestation
- The owner's statement (own voice, SPK001, consent for use in his own non-commercial DRAK project, earlier ChatGPT clips are the same recordings or converted copies) is recorded in a private file outside git: `/home/claude/owner-private/owner_attestation_2027-01-02.md`. Reference ID `OWNER-ATTEST-2027-01-02`.
- This is a self-attestation. It is not a signed licence and not third-party consent. The consent template stays unsigned.
- The nine intake rows now carry that reference in `consent` and a self-attestation string in `license`. Transcripts are still unverified.

## 2. Duplicate check
- `owner_intake.duplicate_report`: normalized cross-correlation at best lag within ±0.5 s, threshold 0.8.
- Result on the nine derivatives: 0 pairs at or above 0.8. Maximum correlation 0.0564 (B1-01 vs B1-02).
- So the nine are distinct recordings at waveform level. The five earlier ChatGPT clips are not accessible, so their equivalence is owner-attested only.

## 3. Masri 100h datasets
- Not fetched. The Hugging Face pages are not on this session's allowlist, and WebSearch did not surface them. Licence text and the owner's claims are therefore **unverified here**.
- Decision: Masri audio is not used for training. Other speakers' rights do not transfer with the CC BY-NC label, as the owner stated.

## 4. Architecture check (from repo evidence, no model re-run)
- ONNX I/O: inputs `tokens`, `stress`, `voice`, `speed`; outputs `audio` and `durations`. Durations are predicted inside the graph, so it is a full text-to-speech network, not a vocoder that takes acoustic features.
- Speaker control is a discrete `voice` ID (0 = male, 1 = female). There is no speaker encoder and no continuous identity control. Owner identity cannot be selected without adaptation.
- Dialect is carried by the phoneme frontend and by whatever the model learned from its training data. It is not a separate controllable input.
- Trainability is unproven: no verified training entry point for the custom NeuralVocoder (see `EGYPTIAN_TRAINING_READINESS_2027-01-01.md`).

## 5. Status
- Training: not started. Data gate: 0 of 9 eligible (transcripts missing).
- Next blocker: listening-verified transcripts for the nine clips, then a pinned training recipe for the custom checkpoint.
