# Correction: source, speaker and rights for batch 1 (2027-01-02)

This correction supersedes the 2027-01-02 attestation and the Masri decision in
`handoff/OWNER_ATTESTATION_AND_MASRI_2027-01-02.md`. Git history is not rewritten. Earlier commits remain.

## What changes
1. The owner does not want his own voice used. No voice clone or replica of the owner is to be built.
2. The nine clips are training data for the engine, not personal recordings of the owner.
3. Speaker identity is unknown. Neutral ID `SPK000` (reserved: unattributed) replaces `SPK001` in the intake.
4. The attestation `OWNER-ATTEST-2027-01-02` is revoked. Its consent and licence references are removed from
   the intake rows. The private record is annotated, not deleted.
5. Source_type is `unknown` for all nine. Provenance has not been established.
6. Earlier statements that the nine clips are the owner's voice, and that the five ChatGPT clips are the same
   recordings, are withdrawn. Those five clips are not in the working set.

## Evidence checked
- Source MP3s: 9 files, no metadata tags of any kind (`ffprobe` format tags empty). No provenance evidence inside the files.
- Duplicate check (normalized cross-correlation, best lag within +/-0.5 s): 0 pairs at or above 0.8; maximum 0.0564.
  The nine are distinct at waveform level. This is not evidence of source or speaker.
- Speaker identity: not established by any file, tag or statement in the repository. Not assumed.
- Transcripts: not verified. No ASR tool is installed (`whisper`, `vosk`, `faster_whisper`, `speech_recognition`
  absent), and package installs are blocked on this account. No drafts were produced, and none are claimed.

## Masri 100h (re-evaluated, still not usable for training)
- Hugging Face pages for `ehabnegm/100-hour-Egyptian-dataset-single-speaker` and `ehabnegm/masri-100h-egyptian-tts-enhanced`
  could not be opened from this session (not on the allowlist), and search did not return them. Their licence and terms are unverified.
- The Masry TTS paper found in search (scitepress 2023) describes a different, self-collected corpus (EGYARA-23, one named speaker,
  20.5 h, 44.1 kHz) with no stated licence. It does not mention the ehabnegm datasets and does not verify them.
- Decision: no Masri audio is used for training. Non-commercial status does not transfer speakers' rights.

## Gate result (`owner_intake.py build`)
- Total 9; training-eligible 0; adapter closed.
- Reasons per clip: source_type is unknown; transcript is missing; license missing; consent reference missing; speaker not attributed (SPK000).
- Rejected for reason of unknown provenance, not for being "not the owner's voice".

## Architecture note
- No change to NeuralVocoder. The model remains a full text-to-speech network with a discrete 2-entry voice ID.
  Dialect and speaker identity are not separable controls without adaptation or a new component. Nothing has been built for that.

## Status
- Training: not started. Not permitted until data passes the gate.
- Next blocker: a rights-cleared source for training data. Options need the owner's decision, for example:
  licensed or commissioned recordings from consenting speakers under written agreements, or an Egyptian corpus whose licence
  and speaker consent are verified. Synthetic model output remains ineligible.
