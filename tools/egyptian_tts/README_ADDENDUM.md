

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
