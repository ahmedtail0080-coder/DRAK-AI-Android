# Egyptian Tiny-Voca asset and reference-source tooling

## Verify the owner-supplied ONNX file

The owner uploaded the model and its SHA-256 was independently recomputed. Exact result:

- File: `tiny-voca-neural-egyptian-fp32.onnx`
- Size: `27,285,164` bytes
- SHA-256: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`

To verify a local copy:

    python3 tools/egyptian_tts/verify_model_asset.py \
      --verify-existing /path/to/tiny-voca-neural-egyptian-fp32.onnx

Add `--inspect-onnx` only where Python ONNX Runtime is installed. The inspection opens the graph and validates metadata; it does not run inference or synthesize speech.

## Fetch the exact Python frontend reference

The next Android frontend step must be compared against the upstream source from the model's immutable revision, not a guessed or unrelated Arabic phonemizer.

    python3 -m pip install huggingface_hub==2.8.0
    python3 tools/egyptian_tts/fetch_reference_source.py

Default output:

    build/egyptian-tts-reference-source/

The script downloads only `README.md`, `config.json`, `LICENSE`, `code/**`, `phonemizer/**`, and `espeak-ng-arz.tar.gz` from revision `608ae27657690b44f18559a44f68b743e7c5604e`. It verifies required components exist and emits:

- `SOURCE_MANIFEST.json`: pinned repository/revision and per-file SHA-256/byte counts.
- `SHA256SUMS.txt`: a conventional per-file checksum list.
- `SOURCE_INFO.txt`: concise provenance and licensing boundary.

GitHub Actions also fetches this exact snapshot and publishes it as the temporary artifact `egyptian-tts-reference-source` for 7 days. The archive is a reference/inspection artifact only; it is not added to the APK or the application repository.

## Important boundary

The source-acquisition tests validate the manifest and required-path checks only. They do not prove Kotlin/Python frontend parity. The existing Kotlin code is still a partial primitive; Arabic G2P, contextual Egyptian lexicon/homograph handling, gendered address, and English Dizione integration must be ported from this pinned source and compared on golden IPA/token/stress vectors before ONNX Runtime is connected to `ReplySpeaker`.


## Run a synthetic-phone ONNX Runtime smoke test

Where Python ONNX Runtime is available:

    python3 -m pip install numpy==1.26.4 onnxruntime==1.20.1
    python3 tools/egyptian_tts/smoke_infer_onnx.py \
      --model build/egyptian-tts/tiny-voca-neural-egyptian-fp32.onnx \
      --report build/egyptian-tts/INFERENCE_SMOKE.json

This opens a CPU session and runs the four-token sequence \`BOS, /b/, /a/, EOS\` once for each checkpoint voice (male ID 0 and female ID 1). It checks the audio and duration output types, shapes, finite waveform samples, and non-negative token durations. The JSON report records the result.

**This is only an acoustic-graph smoke test.** The phone sequence is synthetic. It does not validate Egyptian Arabic text normalization, Cairene pronunciation, Dizione, the native Android engine, or natural-sentence quality.


## Generate the 30-sentence Python reference baseline

The canonical 30-case text corpus is in \`docs/voice/EGYPTIAN_TTS_TEST_CORPUS.md\`. Generate baseline symbols, token IDs, stress IDs, optional flags and run-level IPA using the exact pinned Python sources:

    python3 tools/egyptian_tts/generate_reference_baseline.py \\
      --corpus docs/voice/EGYPTIAN_TTS_TEST_CORPUS.md \\
      --reference-root build/egyptian-tts-reference-source \\
      --espeak-root build/egyptian-espeak-source/build \\
      --dizione-data build/egyptian-tts-reference-source/phonemizer \\
      --output build/egyptian-tts-reference-golden/EGYPTIAN_TTS_REFERENCE_BASELINE_SHAPE_ONLY.json

The reference job builds the pinned GPL-3.0 Cairene eSpeak source first and verifies that the \`arz\` voice is present. It also applies DRAK's Unicode digit normalization (Arabic-Indic and Persian digits to ASCII) before invoking the reference splitter; the upstream run splitter otherwise skips standalone non-ASCII digits.

**Scope is intentionally limited:** the initial baseline sets \`ARZ_LEXICON=off\`, so generated-paradigm contextual homograph/gender resolution is disabled. It yields an inspectable baseline for all 30 sentences, not full frontend parity. The JSON report records this limitation and source/runtime fingerprints.


## Cairene eSpeak JNI bridge (engineering build, not app-integrated)

The minimal JNI bridge in android_jni/ calls the pinned eSpeak-NG C API with the arz voice and returns IPA text for an Arabic-only run.

- nativeInitialize(dataParentDirectory) expects a directory containing a child folder named espeak-ng-data.
- nativePhonemize(text) returns IPA from the arz voice.
- nativeShutdown() releases the process-global eSpeak instance.

GitHub Actions runs a Java-to-JNI host smoke with IPA assertions, then cross-compiles only arm64-v8a for Android API 27 and publishes the shared library, the corresponding pinned GPL source archive, license notice and build metadata as egyptian-espeak-jni-arm64.

**Important:** this JNI bridge is not a standalone raw-text TTS engine. It does not perform the full Arabic normalizer, numbers, contextual homograph/gender resolution, Dizione, phrase orchestration, ONNX inference or playback. It is not wired to ReplySpeaker and is not bundled in the APK. The linked eSpeak-NG-ARZ code is GPL-3.0; maintain the corresponding source and notice obligations before distribution.


**Data path detail:** pass the directory that directly contains eSpeak's compiled files (for example phontab, phondata and voice dictionaries), not its parent folder. The host CI path is build/egyptian-espeak-host/espeak-ng-data.


## Minimized Cairene eSpeak data bundle

The JNI build packages only the data required for the Arabic eSpeak path: core phoneme data and intonation tables, Arabic base and Cairene dictionaries (`ar_dict`, `arz_dict`), the `ar`/`arz` language metadata, and standard eSpeak voice profiles.

Non-Arabic dictionaries (including the English dictionary) are excluded because DRAK sends English runs through Dizione. The build runs the Java/JNI smoke against the minimized data directory itself before publishing it. The temporary artifact contains `espeak-ng-arz-data.tar.gz`, `ESPEAK_DATA_MANIFEST.json`, data SHA-256, the JNI library and its GPL-3.0 corresponding-source archive.

Local measurement: approximately 41 MB uncompressed and 16 MB compressed. The exact CI values are written to BUILD_INFO. No data bundle is included in the APK by this step.


## Portable Dizione unknown-word G2P weights

The pinned Dizione unknown-word network has 458,682 float32 parameters and is separate from the full English text frontend. Use:

    python3 tools/egyptian_tts/export_dizione_g2p.py \
      --phonemizer-dir build/egyptian-tts-reference-source/phonemizer \
      --output-dir build/dizione-g2p-portable

The exporter writes `dizione-g2p-weights.f32le`, a JSON configuration, and a tensor manifest containing stable tensor ordering, shapes, byte offsets and SHA-256 digests. It rejects unexpected tensor names/shapes, non-finite values and non-empty output directories. CI also generates reference predictions for 22 representative English words, including ChatGPT, OpenAI, iPhone, Android and Cairo.

This is the unknown-word spelling-to-CMU-phone network only. It does not include the English dictionary, text normalizer, phrase/homograph rules, morphology, aligner or phone conversion stage. Those are the next separate Kotlin-port tasks.


**CTC output detail:** the neural output layer has 70 classes for 69 CMUdict symbols because class 0 is the CTC blank. The exporter validates this extra output row explicitly; Dizione's greedy decoder removes blank and repeated labels.


## Kotlin Dizione G2P implementation and parity test

DizioneUnknownWordG2P.kt implements the pinned two-layer bidirectional GRU and CTC greedy decoder in Kotlin, including NFKD spelling normalization, slot/letter embeddings, SHA-256-verified little-endian float32 weight loading, exact tensor-shape/order validation and CTC blank/repeat collapse.

The optional CI parity test loads the exported Python weights/config/manifest plus 22 Python reference predictions and compares every Kotlin CMU phone sequence exactly. It runs in the dedicated dizione-kotlin-parity job, after the reference-source job has published the weights and vectors.

This proves only Dizione's unknown-word spelling-to-CMU G2P stage. It does not yet implement the full English Dizione pipeline, CMU-to-IPA conversion or Egyptian mixed-run orchestration.


## Kotlin IPA tokenizer golden vectors

The pinned Python frontend generates an Arabic-only reference fixture for the 30 canonical sentences. It records 48 Arabic-run IPA strings and the exact word/phone/stress segmentation expected from the pinned reference tokenizer. The reference run enables the upstream ambiguous.tsv readings but disables the expensive generated paradigm-context tag dump.

The fixture is stored as a deterministic compressed Base64 resource at app/src/test/resources/egyptian_arabic_ipa_golden.tsv.gz.b64. A JVM unit test decompresses it, passes every IPA string through Kotlin's EgyptianTextFrontend.tokenizeIpa(), and compares exact phones, word boundaries and stress values. CI regenerates the plain TSV from the pinned upstream source, decompresses the checked-in Base64/GZIP fixture, and compares the decoded bytes with cmp so compression-library versions cannot create false drift.

**Scope:** this verifies IPA tokenization only. It does not prove raw-text normalization/G2P parity, generated contextual gender tags, English Dizione integration, ONNX audio quality, or Android playback.


## Python/Kotlin front-end stage differential

The second golden resource compares the early text front-end stages before phonemization:
- Unicode normalization and protected number separators;
- pause punctuation and phrase segmentation;
- Arabic/English run splitting and article prefixes.

The Python reference is evaluated for all 30 canonical sentences. The checked-in compressed resource is decompressed by CI and compared byte-for-byte with a fresh fixture. A JVM unit test compares the Kotlin normalize(), splitPhrases(), and runs() outputs against those pinned expected values.

This is deliberately a differential test. Any mismatch is a real portability gap to fix before raw-text ONNX inference; it is not evidence that Arabic G2P or contextual lexicon behavior is already complete.

## Egyptian voice dataset preparation (WAV recordings)

These tools prepare recordings. They do not train anything, and they never modify the audio.

1. **Validate** every WAV (16-bit PCM, stdlib only):

       python3 tools/egyptian_tts/dataset_wav.py /path/to/recordings --json build/dataset/validation.json

   Each file gets `pass`, `review` (usable after a check or preprocessing), or `reject`, with the reasons and the measured facts (duration, levels, silence, clipping, DC offset, click steps, SHA-256).

2. **Build the manifest** from a metadata CSV with the columns `file, speaker_id, source_type, text, transcript_verified, license, consent, recording_group`:

       python3 tools/egyptian_tts/dataset_manifest.py \
         --audio-dir /path/to/recordings --metadata metadata.csv \
         --out build/dataset/manifest.jsonl

   The manifest keeps the original transcript (`text_raw`) and adds a dialect-preserving normalized form (`text_normalized`). Normalization is NFKC plus removal of invisible characters and tatweel. It keeps diacritics and Egyptian spelling and never converts to MSA.

3. **Split** eligible rows into train, val, and test, without leakage:

       python3 tools/egyptian_tts/dataset_split.py \
         --manifest build/dataset/manifest.jsonl --out-dir build/dataset/splits --by speaker

   `--by speaker` keeps every recording of a speaker in one split. `--by text` keeps every recording of one sentence in one split. The split is a hash, so it is deterministic. The command exits non-zero if a speaker, sentence, or audio hash spans two splits.

### Training gate (enforced in code)

A recording is `training_eligible` only when **all** of these hold:

- the validator verdict is `pass`;
- `source_type` is `human_recording`. **Synthetic output from the model is never training data**, because training on it only copies the model;
- a non-empty `speaker_id`;
- the transcript is verified by a person (`transcript_verified` = yes);
- `license` and `consent` are filled in and not `unknown`;
- the audio is not a byte-identical duplicate of an earlier file.

Only `training_eligible` rows are split. No training run may start from a manifest with zero eligible rows.

### Tests

    python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py' -v

The dataset tests generate their own WAV fixtures in temp directories. No audio is committed.

## Recording kit, ONNX summary and quality metrics (2027-01-01)

- `recording_prompts.py check <csv>` validates the prompt kit (`docs/voice/recording-kit/egyptian_recording_prompts.csv`): hard errors for MSA markers, duplicates, overlap with evaluation or owner sentences, coverage minimums; warnings for missing Egyptian markers that a native speaker must review. `fill` recomputes word counts and length classes.
- `onnx_graph_summary.py <model.onnx> [--json out.json]` reads the ONNX graph with the standard library only: inputs, outputs, operator counts, initializers and parameters.
- `voice_quality_metrics.py <cases.json>` computes character error rate against an ASR transcript, MSA drift, and duration ratio against a human reference. Thresholds are provisional until calibrated on human recordings.
- Templates and instructions for recordings: `docs/voice/recording-kit/` (manifest header, speaker metadata, consent and licence, recording instructions). Real speaker files and signed forms stay in private storage.
- Readiness and training path: `docs/voice/EGYPTIAN_TRAINING_READINESS_2027-01-01.md`.


## Python frontend parity and guarded dataset adapter

The Python mirror lives in \`frontend_parity.py\`. It reads the 84-symbol inventory directly from \`EgyptianSymbolInventory.kt\` and mirrors the deterministic Kotlin stages: normalization, phrase splitting, Arabic/English run splitting, IPA longest-match tokenization, combining-mark grouping, length/gemination, stress, optional English article phones and model token assembly. It does **not** infer IPA from Arabic text.

The legacy \`golden_ipa_to_onnx.py\` functions and command-line entry point are preserved, but they now delegate to \`frontend_parity.py\` so there is one tokenizer implementation.

Run the frontend and golden regressions with the normal CI command:

    python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py' -v

The parity tests compare all 30 checked-in frontend-stage vectors (43 phrases / 58 runs), all 48 IPA vectors (1,080 phones, exact symbol identity, word boundaries and stress), and Arabic-only owner reference token/stress/optional arrays where IPA is available. A golden pass covers those fixtures; it does not prove arbitrary G2P or audio quality.

### Prepare model input rows from already-verified audio and IPA

The guarded adapter consumes an eligible manifest plus a separate IPA JSONL produced by a pinned G2P process:

    python3 tools/egyptian_tts/dataset_adapter.py \
      --audio-dir /private/path/to/recordings \
      --manifest /private/path/to/manifest.jsonl \
      --ipa-jsonl /private/path/to/verified-ipa.jsonl \
      --out /private/path/to/model-inputs.jsonl

Each IPA JSONL row has this shape:

    {"file":"speaker01/clip001.wav","text_sha256":"<sha256 of exact UTF-8 text_raw>","g2p":{"engine":"espeak-ng-arz","revision":"<7-64 hex chars>"},"phrases":[{"runs":[{"text":"Arabic run exactly as split from the transcript","ipa":"..."}],"punctuation":"?"}]}

The adapter verifies that phrase and run text exactly matches the current frontend, transcript hashes match, the current WAV still has the manifest SHA-256 and byte length, and the audio is 24 kHz mono 16-bit PCM. It reuses the manifest eligibility gate, blocks protected evaluation sentences, validates pinned IPA provenance and transcript/run alignment, and emits symbol/token/stress/optional arrays. It does not produce waveform tensors or train a model.

**Film sources are not currently an eligible \`source_type\`.** Do not mark movie dialogue as \`human_recording\` to bypass the gate. A separate licensed-media source type and provenance/rights review must be added before film clips can enter training. A public video, streaming link or subtitle file is not proof of training permission. Keep such source audio and rights records private.


## Pinned PyTorch checkpoint verification (CI only)

The official checkpoint is published separately from the source-only reference artifact:

- Repository: \`oddadmix/tiny-voca-neural-egyptian-code-switching\`
- Revision: \`608ae27657690b44f18559a44f68b743e7c5604e\`
- File: \`tiny-voca-neural-egyptian-code-switching.pt\`
- Publisher-listed SHA-256: \`a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344\`

\`fetch_checkpoint.py\` downloads only that immutable revision and checks the downloaded bytes against the publisher-listed digest before finalizing the file. The file is kept in a temporary CI workspace, never in Git.

\`verify_checkpoint.py\` uses the upstream \`tiny_voca_neural.load(..., check_frontend=True)\` path, which checks the checkpoint format, frontend fingerprint and strict state-dict keys. It then phonemizes two representative Egyptian/code-switched sentences and compares PyTorch and the pinned ONNX graph using identical token IDs, stress arrays, speed and both voices. It checks exact durations, finite output, max absolute error and SNR.

This gate proves checkpoint integrity/loadability and PyTorch-vs-ONNX inference parity only. It is not a training run, it does not establish natural-speech quality, and it does not activate or integrate the model into Android. The CI checkpoint artifact is retained for one day only.
