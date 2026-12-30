# Egyptian TTS — exporter compatibility audit

**Audit date:** 2026-12-30  
**DRAK work branch:** `claude/egyptian-tts-step-1-architecture-2026-12-30`  
**Scope:** Static source audit only. No Egyptian checkpoint was downloaded, loaded, or exported in this audit.

## 1. Pinned upstream source examined

Repository: [n4ze3m/tiny-voca](https://github.com/n4ze3m/tiny-voca)  
Inspected `main` commit: `e9965de36e9e869b2b25746736dfbfbc4cf47a79` (2026-12-29). Use this immutable commit for any reproducibility experiment; do not build against moving `main`.

Relevant files at that revision:

- `src/tiny_voca/text.py`
- `src/tiny_voca/config.py`
- `src/tiny_voca/infer.py`
- `src/tiny_voca/export.py`

## 2. Direct compatibility blockers

The upstream exporter is a complete graph for **its own** Tiny-Voca source-filter model, but it cannot safely be applied unchanged to the Egyptian checkpoint.

| Contract | Upstream `n4ze3m/tiny-voca` | Egyptian tiny-voca model card |
|---|---|---|
| Phoneme inventory | 76 symbols in `src/tiny_voca/text.py` | 84-symbol shared Egyptian + English inventory |
| Frontend | English eSpeak or Dizione; frontend fingerprint is part of the checkpoint contract | `arz_frontend` for Egyptian Arabic, Cairene eSpeak fork (`arz`) and Dizione for English |
| Speaker IDs | `F2`, `M2` | `arzcs_female`, `arzcs_male` |
| Checkpoint architecture | Upstream `Config` and `TinyVoca` | Egyptian adaptation of Tiny-Voca acoustic architecture |
| Checkpoint validation | Strict frontend-fingerprint check and strict state-dict loading | Must use the Egyptian fork's own expected config/inventory |

The incompatibility is enforced in code, not just naming:

- `Config.__post_init__()` rejects a `vocab_size` that differs from the length of upstream `SYMBOLS` (76).
- `infer.load_model()` checks the stored frontend fingerprint and loads the model state dict with `strict=True`.
- Upstream `export.main()` calls `match_frontend()` and `load_model()` before export.
- Upstream `Config.speakers` defaults to `("F2", "M2")`; the model card documents the Egyptian voice names above.

Therefore the English/base exporter is **not a drop-in Egyptian exporter**. A direct run should fail its vocabulary/frontend/config contract or strict state-dict load. Do not modify the upstream vocabulary to 84 as a shortcut: that changes embedding IDs and is not proof of weight/token alignment.

## 3. What the Egyptian model card does establish

The neural Egyptian model card says:

- Its text/acoustic model is the model from `oddadmix/tiny-voca-egyptian-code-switching`, trained for 200k steps with durations calibrated on validation data.
- The neural variant retains the auxiliary mel head and replaces the original source-filter waveform synthesizer with a Vocos-style neural generator.
- The source-filter variant is the same acoustic model with its original synthesizer.
- The frontend is Egyptian-specific and has its own 84-symbol inventory.
- The neural model's normal path is Python; its model card still states no ONNX export is included.

This confirms there is a source-filter Egyptian reference worth examining, but it does **not** prove that the upstream English checkpoint loader/exporter can load it.

## 4. Correct next experiment

Do not try to load the Egyptian weights with unmodified upstream `n4ze3m/tiny-voca` code. Instead:

1. Obtain the exact immutable revision and file manifest of `oddadmix/tiny-voca-egyptian-code-switching` (the source-filter reference linked by the newer model card).
2. Inspect that repository's bundled `code/tiny_voca/` source, Egyptian `arz_frontend`, checkpoint config, symbol ordering, and speaker mapping. Record every revision and SHA-256.
3. Use the **Egyptian repository's own model classes** to instantiate the source-filter checkpoint. Confirm state-dict key coverage, config, vocabulary size, frontend fingerprint, voice IDs, and waveform output before export.
4. Port/adapt the upstream one-utterance `Exportable` waveform graph to those exact Egyptian model classes and symbols. Keep the original upstream exporter source revision pinned for reference; do not wholesale copy a mismatched loader.
5. Verify the Android graph contract (input/output names, dtypes, ranks, dynamic axes, opset, output sample rate) from the generated ONNX file itself.
6. Compare the exported graph to the Egyptian PyTorch source-filter output on the full 30-sentence corpus for both voices. Record max/mean absolute error, SNR, duration equality and deterministic seed/noise behavior. Listen to the results.
7. Compare listening quality against the newer neural reference samples/model before choosing a production voice. Export success alone is not quality approval.

If the old source-filter checkpoint/source cannot be accessed or its export path is unsuitable, return to the neural path and export the acoustic predictor plus neural generator as a coordinated pipeline. Do not use the standalone 27.3 MB neural generator file as complete TTS.

## 5. Current decision

- **Quality target:** newer neural Egyptian model.
- **Feasibility route:** investigate the original Egyptian source-filter implementation using its own source and checkpoint, adapting the complete-graph export logic to its 84-symbol frontend.
- **Rejected:** running the unmodified English exporter/checkpoint loader directly against Egyptian weights.
- **Not yet done:** no model weights downloaded, no Python model loaded, no ONNX generated, no audio rendered, no Android code or dependency added, no APK built, no OPPO device test.

## 6. Sources

- Egyptian neural model card and architecture/frontend/model contract: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching
- Upstream Tiny-Voca source revision: https://github.com/n4ze3m/tiny-voca/tree/e9965de36e9e869b2b25746736dfbfbc4cf47a79
- Upstream symbol inventory: https://github.com/n4ze3m/tiny-voca/blob/e9965de36e9e869b2b25746736dfbfbc4cf47a79/src/tiny_voca/text.py
- Upstream config and strict vocabulary validation: https://github.com/n4ze3m/tiny-voca/blob/e9965de36e9e869b2b25746736dfbfbc4cf47a79/src/tiny_voca/config.py
- Upstream checkpoint loader and frontend fingerprint: https://github.com/n4ze3m/tiny-voca/blob/e9965de36e9e869b2b25746736dfbfbc4cf47a79/src/tiny_voca/infer.py
- Upstream full source-filter ONNX export wrapper: https://github.com/n4ze3m/tiny-voca/blob/e9965de36e9e869b2b25746736dfbfbc4cf47a79/src/tiny_voca/export.py
