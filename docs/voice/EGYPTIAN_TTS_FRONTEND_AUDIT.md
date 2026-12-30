# Egyptian TTS — Android frontend integration audit

**Audit date:** 2026-12-30  
**Scope:** Static inspection of the official Egyptian neural model source and its merged ONNX export. No checkpoint was downloaded or executed in this work session; no Android runtime code changed.

## 1. Pin the actual model/export source

Model repository: [oddadmix/tiny-voca-neural-egyptian-code-switching](https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching)

- Model revision inspected from the resolved source: `608ae27657690b44f18559a44f68b743e7c5604e`.
- The ONNX exporter was added in source commit `715ae05` (under `code/export_neural_onnx.py`).
- The ONNX artifact appears in the model repository file listing as `tiny-voca-neural-egyptian-fp32.onnx`, 27.3 MB.
- Checkpoint: `tiny-voca-neural-egyptian-code-switching.pt`, about 23 MB.
- eSpeak fork archive: `espeak-ng-arz.tar.gz`, 54.1 MB compressed.
- Egyptian voices: `arzcs_female`, `arzcs_male`.
- Model and Python code are Apache-2.0; the bundled eSpeak-NG `arz` fork is GPL-3.0. Dizione's bundled CMU dictionary has its own license file. Audit notices and corresponding-source obligations before redistributing bundled native assets.

## 2. Correct ONNX graph boundary

**Important correction to the earlier handoff:** the merged `ExportableNeural` wrapper is not merely a Vocos/vocoder graph. Its `forward(tokens, stress, voice, speed)` explicitly runs the acoustic model and neural waveform generator:

1. token + stress + voice embeddings;
2. text encoder;
3. duration predictor and token-to-frame expansion;
4. prosody prediction (including vowel/voicing constraints);
5. acoustic stack;
6. mel head, four-block ConvNeXt generator and inverse-STFT synthesis.

The ONNX graph therefore implements **phoneme-sequence-to-waveform** synthesis, with the complete trained acoustic model and neural generator inside the graph.

The exported contract documented in `code/export_neural_onnx.py` is:

| Input | Type / shape | Meaning |
|---|---|---|
| `tokens` | int64 [1, N] | Exact model symbol IDs, including BOS/EOS |
| `stress` | int64 [1, N] | Stress marker per symbol |
| `voice` | int64 [1] | Model voice index |
| `speed` | float32 [1] | Speaking-rate control |

| Output | Type / shape | Meaning |
|---|---|---|
| `audio` | float32 [1, samples] | 24 kHz waveform |
| `durations` | int64 [1, N] | Predicted frame duration per symbol |

The exporter targets opset 17 and declares dynamic token/sample axes. It replaces complex STFT/ISTFT operations with standard real ONNX operations and advertises no custom ONNX operators. The 27.3 MB model graph is already published; DRAK does not need to invent/export the acoustic model again. It still needs to verify the artifact revision/hash and run the same graph with ONNX Runtime Android.

**What the graph does not include:** raw-text normalization, Egyptian/English segmentation, Egyptian G2P, English Dizione phonemization, punctuation/spacing, stress extraction from IPA, and mapping IPA symbols to the exact 84 model token IDs. Those are the remaining frontend boundary.

## 3. Frontend source modules and responsibilities

The model repository bundles these Python modules:

### Egyptian text handling

`code/arz_frontend/` contains:

- `clean.py`, `normalize.py`, `numbers.py`: text cleaning, Arabic normalization, number/date/money expansion.
- `lexdata.py`, `lexicon.py`: Egyptian lexicon and pronunciation support.
- `homographs.py`: context-sensitive disambiguation (including ambiguous undiacritized words).
- `gender.py`: addressee gender detection / masculine-feminine address handling.
- `variants.py`, `sandhi.py`, `postprocess.py`: pronunciation variants, connected-speech behavior and IPA post-processing.
- `latin.py`: coordination around Latin-script spans.
- `phonemize.py`, `pipeline.py`: orchestrate the Arabic G2P pipeline.

The frontend is not a simple transliteration table. Preserve its word-level and sentence-level context.

### Arabic G2P engine

The model's `arz_frontend/phonemize.py` invokes the **specific bundled eSpeak-NG fork** with the `arz` voice and IPA output. Its source comments explicitly warn that a stock eSpeak-NG installation will not reproduce the trained Cairene stress rule.

The reference invocation is equivalent to:

```text
espeak-ng -xq --ipa -v arz
```

The fork's `espeak-ng-data/arz_dict` is part of the behavior and fingerprint. Android should not use the phone's platform TTS or generic Arabic locale as a replacement for this G2P stage.

### English G2P and code switching

`code/dizione/` supplies the English phonemizer and dictionary data. The top-level Tiny-Voca text frontend splits Arabic and Latin runs, phonemizes each through the corresponding frontend, inserts Egyptian article behavior for `الـ` before English words, adds word spacing and punctuation tokens, preserves stress and optional IPA tokens, then maps each IPA symbol into the model's append-only symbol list.

### Exact 84-symbol contract

`code/tiny_voca/text.py` builds the shared 84-symbol inventory from special tokens, punctuation, Arabic/English consonants and vowels. The source explicitly marks the ordering append-only because changing or removing a symbol invalidates checkpoints.

The same file creates `SYMBOL_TO_ID`, `PHONE_IDS`, and returns the exact `symbols`, `ids`, `stress`, and optional-token arrays. Android must load or generate a versioned table from this pinned source; do not recreate the token IDs manually from a remembered count.

## 4. Android implementation shape

Keep the ONNX graph and the frontend separate:

**Kotlin layer**
- sentence splitting and request lifecycle;
- normalization orchestration and Arabic/Latin run handling;
- frontend result validation: every token ID within the checkpoint's vocabulary; `tokens.size == stress.size`; BOS/EOS exactly once; correct punctuation/space/special symbols;
- voice selection mapped to exact model speaker indices;
- ONNX Runtime session management and playback/stop callbacks.

**Native layer**
- compile the model's exact eSpeak-NG `arz` fork for Android ARM64 with NDK;
- expose a narrow JNI API returning the same IPA output as the reference `-xq --ipa -v arz` call;
- bundle the matching `espeak-ng-data`, including `arz_dict`, under the checked model/frontend asset manifest;
- do not rely on starting a command-line process with an executable file extracted from app storage; use a shared library/JNI integration.

**Pure Kotlin frontend port**
- port and parity-test the Python normalization, homograph, gender, sandhi and IPA-token logic;
- port or implement the Dizione English G2P and its necessary dictionary tables, respecting its own license;
- retain model-specific handling of `الـ`, Egyptian numbers, English code-switching, sentence context and stress.

A mixed implementation is expected: native eSpeak for the Cairene IPA engine, Kotlin for Android orchestration and deterministic frontend logic. Do not embed CPython/PyTorch in the final APK.

## 5. Frontend parity test plan

Before wiring the frontend to ONNX, create gold fixtures produced by the pinned Python reference:

- raw sentence;
- normalized Arabic/Latin runs;
- addressee gender decision;
- Arabic IPA per run;
- English IPA per run;
- final ordered symbol list;
- token IDs;
- stress IDs;
- optional-token positions;
- selected voice index.

Use the 30 canonical inputs in `EGYPTIAN_TTS_TEST_CORPUS.md`, plus additional cases for:
- punctuation and paragraph boundaries;
- Egyptian numbers, money, dates and time;
- hamza/alef/ta marbuta variants;
- negation and connected speech;
- masculine/feminine addressee forms;
- ambiguous homographs;
- `الـ` assimilation before English initial consonants;
- acronyms, mixed Latin/Arabic text and names.

Require exact match for symbol IDs and stress vectors against the pinned reference. A word that maps to `<unk>` must be reported, never silently swallowed.

## 6. Recommended next implementation step

Do not add the ONNX Runtime dependency or change `ReplySpeaker` yet. First add a separate `voice-frontend/` (or similarly isolated) Android/Kotlin module containing:
1. a versioned 84-symbol ID table generated from the pinned model source;
2. deterministic text segmentation / token-contract tests;
3. the JNI wrapper interface for the `arz` eSpeak fork, with native build deferred until source/license review is complete;
4. gold-vector fixture format and a runner that compares Android frontend output with the reference fixtures.

Then add the native eSpeak build and Dizione port in separate commits, each with exact parity evidence. After token IDs and stress vectors match, wire the published ONNX graph into the Android app.

## 7. Sources

- Model card and model architecture: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching
- Exporter source: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/export_neural_onnx.py
- Neural model wrapper/loader: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/tiny_voca_neural.py
- Model symbol table and tokenizer: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/tiny_voca/text.py
- Egyptian frontend modules: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/tree/608ae27657690b44f18559a44f68b743e7c5604e/code/arz_frontend
- eSpeak frontend integration: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/arz_frontend/phonemize.py
- English Dizione frontend: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/tree/608ae27657690b44f18559a44f68b743e7c5604e/code/dizione
