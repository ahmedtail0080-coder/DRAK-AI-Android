# Egyptian neural TTS — first real-text ONNX audio run (2026-12-31)

## Result

**Real text-to-waveform inference succeeded** for the owner-supplied Egyptian ONNX model on a Linux x86_64 cloud host. This run generated six non-empty mono PCM16 WAV files: three Egyptian/code-switched sentences, each rendered with the male and female speaker IDs.

This is a model/frontend integration milestone, **not** an Android feature release. No APK source, manifest, dependency, installed TTS fallback, or app packaging was changed by this run.

## Verified model and pinned frontend

- Model: `tiny-voca-neural-egyptian-fp32.onnx`
- Size: `27,285,164` bytes
- SHA-256: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`
- Model repository: `oddadmix/tiny-voca-neural-egyptian-code-switching`
- Model/frontend source revision: `608ae27657690b44f18559a44f68b743e7c5604e`
- Frontend version: `arzcs-1`
- eSpeak fork: source archive from the same pinned package, built successfully as eSpeak NG 1.53.0 with the Cairene `arz` voice.
- ONNX Runtime: native C API v21 from ONNX Runtime 1.21.0, CPU provider, one intra-op thread.
- ONNX session: loaded successfully; CPU memory arena disabled for bounded memory behaviour.
- Audio output: 24,000 Hz, mono, PCM16 WAV.
- Voice IDs from the pinned model configuration: 0 = `arzcs_male`; 1 = `arzcs_female`.

## Text frontend validation

The exact pinned Python text frontend produced token and stress arrays for all three owner test sentences. In every case:

- token count equals stress count;
- every token maps into the model's 84-symbol inventory;
- no unknown symbols were emitted;
- each input included model BOS/EOS framing and was below 200 tokens.

| Case | Tokens | Unknown symbols |
|---|---:|---:|
| Egyptian introduction | 126 | 0 |
| Egyptian explanation | 99 | 0 |
| English + Egyptian code-switch | 64 | 0 |

## Generated WAV results

Inference timings below are from the cloud x86_64 host only. They are **not** OPPO A3s performance estimates.

| Text case | Voice | Audio duration | ONNX inference | RTF | WAV SHA-256 |
|---|---|---:|---:|---:|---|
| Introduction | male | 8.683 s | 0.1918 s | 0.02209 | `f19ad8eed580db6bbddac4dc962916d4f7b5b3ee05396d3eca2556c3ea6e60f3` |
| Introduction | female | 8.864 s | 0.1893 s | 0.02135 | `96f16b971831867b2432891bb40958b3e01e69b95949b2be703593a9c7e2c39d` |
| Egyptian explanation | male | 6.432 s | 0.1131 s | 0.01758 | `26b2cce5ebb692c79dfaa12e8f7919c09bcb7d64f1e9a74cb1e691ca16605382` |
| Egyptian explanation | female | 6.571 s | 0.1161 s | 0.01767 | `0f9eb5108673199d448f29989974ef57bbd63fdc11cc431acfec64a9ca98e9c1` |
| Code-switch | male | 5.600 s | 0.0944 s | 0.01686 | `9f156212a7237a64ef20ff0a6e7160fd1ca95ae129ab675c5707e9d61ca0946e` |
| Code-switch | female | 5.664 s | 0.0951 s | 0.01679 | `85ee4f50d3a92e1d54236ba224ba9ed2b47ac5c95e824900345d55f3c6a9a329` |

The six WAV files and a machine-readable `REPORT.json` were delivered to the owner as a separate ZIP artifact in the conversation. The model binary and WAV files are intentionally not committed to this public source repository.

## Important limits

1. **Human listening review is still required.** Successful graph execution, non-empty waveform checks and valid tensor output do not establish that every word is intelligible or naturally pronounced.
2. No independent ASR transcript/word-error evaluation was run for these six samples.
3. No physical OPPO A3s / Android API 27 test has been run. The measured host timings and memory do not predict phone behaviour.
4. The reference Arabic frontend uses the pinned Cairene eSpeak-NG fork, which is GPL-3.0. It was built and used only in the external reference-generation environment. No GPL binary/source was added to the Android APK or integrated into app code by this step. Any Android distribution decision requires a separate licence review and owner approval.
5. No PyTorch checkpoint comparison was performed; the reference source archive used here did not include the model checkpoint.

## Next acceptance gates

- Owner listens to both speaker samples and confirms whether the output is recognizably Egyptian and intelligible.
- Review any mispronounced words against the source IPA/token/stress records in the delivered report.
- Test ONNX Runtime and the chosen frontend packaging on API 27 / ARM64, then measure on the physical OPPO A3s.
- Keep the existing installed Android TTS fallback until those checks pass.
- Decide the GPL frontend delivery/licensing architecture before adding it to the application.
- Only then propose a separate app integration PR. Do not mark the Egyptian voice as complete before device and licence gates pass.
