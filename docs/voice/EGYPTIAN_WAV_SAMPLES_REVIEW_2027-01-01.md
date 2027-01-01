# Review of the attached WAV samples (2027-01-01)

## What the ZIP contains

File: `egyptian-wav-samples.zip`, 278,251 bytes, SHA-256 `acecff61484cc49975ffd7bd20a35a665c66a892ee624a3c75634227085011be`. The ZIP passes its CRC test.

It holds **one** file: `dahrooga-own01-male-companion.wav`, SHA-256 `0dbd3a72e60017916238bc8e410a800b0968435399b4d2085a09ce2bb20173c1`.

| Property | Value |
|---|---|
| Format | RIFF WAVE, PCM, uncompressed |
| Channels / bit depth | 1 (mono) / 16-bit |
| Sample rate | 24,000 Hz (the model's native rate) |
| Frames / duration | 208,384 / 8.683 s |
| Peak / RMS (normalised) | 0.3005 / 0.0364 |
| Clipped samples | 0 |
| DC offset | -0.000013 |
| Sample-to-sample steps above 0.75 full scale | 0 |
| Leading / trailing silence | 40 ms / 400 ms |
| Longest silent run (20 ms windows, RMS < 0.003) | 620 ms |
| Distinct sample values | 9,723 |

Validator verdict: **pass** (`dataset_wav.py`, no reject or review reasons).

The audio is not a recording of a person. It is the output of the pinned ONNX model (`tiny-voca-neural-egyptian-fp32.onnx`, male voice ID 0), synthesised from the OWN01 sentence. Three facts establish this:

- the sample count (208,384), peak (0.3005), and RMS (0.0364) match the reference OWN01 male output stored in `app/src/test/resources/egyptian_owner_sentences_reference_lexicon_on.json` to the digits stored there;
- the file was produced by the CI job that runs the model on the emulator (`53079972505`);
- the sampling rate and the absence of any room noise are what a TTS output looks like, not a microphone recording.

The file's bytes differ from the fixture's `wav_sha256` for this clip. That is expected if the header or quantisation differs between the Python reference export and the on-device output. It was not verified.

The ZIP contains no OWN02 or OWN03 clips, no female clips, and no human speech. It contains no transcripts other than the synthesis input text.

## What this means for training

A model cannot learn Egyptian pronunciation from its own output. Training on this file would teach the model to reproduce itself, with no new information. The training gate in `tools/egyptian_tts/dataset_manifest.py` therefore excludes it, for four independent reasons:

1. `source_type` is `synthetic_model_output`;
2. the transcript is not verified by a person;
3. the licence is unknown;
4. no consent reference is given.

Result: **0 training-eligible recordings** from the attachment.

## Where the same file already lives in the repository

The branch already contains a byte-identical copy at `docs/voice/artifacts/dahrooga-own01-male-companion.wav` (416,812 bytes, SHA-256 `0dbd3a72…`), added by the owner's commits `9998292`/`342ffba` and documented in `docs/voice/artifacts/README.md`. That copy is not removed or changed by this review.

The owner's rule says large WAV or ONNX files do not belong in the repository. This 416 KB clip is a synthetic sample, not private speech, so it is not sensitive. It still breaks that rule, and the owner should decide whether to keep it in the repository or move it to a CI artifact. No audio was added by this review.

## What was built

- `tools/egyptian_tts/dataset_wav.py`: stdlib-only WAV validator (format, duration, levels, clipping, DC offset, clicks, silence, truncation, and unreadable files).
- `tools/egyptian_tts/dataset_manifest.py`: JSONL manifest with provenance, transcript status, dialect-preserving normalisation, and the eligibility gate.
- `tools/egyptian_tts/dataset_split.py`: deterministic split by speaker or by sentence, with leakage detection.
- 32 unit tests (`test_dataset_wav.py`, `test_dataset_manifest.py`, `test_dataset_split.py`). They generate WAV fixtures in temp directories, so no audio is committed. The full tools suite runs 72 tests, all passing, with the CI command.

## What is missing before training can start

1. **Human recordings.** Egyptian speakers reading scripted sentences, in WAV or a lossless format that can be converted to 16-bit PCM.
2. **Verified transcripts.** A native speaker must confirm that each transcript matches its recording, or the transcript must come from the recording script.
3. **Speaker IDs, licence, and consent.** Each speaker needs a consent reference and a licence for the recording.
4. **A decision on where the data lives.** Private recordings must not go into this public repository. The repository holds only the tools and this document.

## Next concrete step

Once recordings and metadata arrive:

    python3 tools/egyptian_tts/dataset_wav.py <recordings>
    python3 tools/egyptian_tts/dataset_manifest.py --audio-dir <recordings> --metadata <csv> --out <manifest>
    python3 tools/egyptian_tts/dataset_split.py --manifest <manifest> --out-dir <splits> --by speaker

Then pass verified transcripts through the pinned Egyptian frontend (CI) to get IPA, token IDs, and stress IDs for each sentence, so the training data uses the same front end as the app. No training starts until the manifest has eligible rows and the split report shows no leakage.
