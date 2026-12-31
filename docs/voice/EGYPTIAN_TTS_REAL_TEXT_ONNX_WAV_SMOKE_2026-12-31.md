# Egyptian ONNX TTS — real-text WAV smoke (2026-12-31)

## Result

**The supplied ONNX graph was run with real Egyptian/English text tokens and produced six non-empty WAV files.** This is the first end-to-end text-frontend → ONNX Runtime CPU → WAV result in this workstream. It is still a cloud-host reference run, not Android/OPPO acceptance and not a human quality sign-off.

## Model identity

- Asset: `tiny-voca-neural-egyptian-fp32.onnx`
- Bytes: `27,285,164`
- SHA-256: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`
- Pinned upstream repository: `oddadmix/tiny-voca-neural-egyptian-code-switching`
- Pinned source revision: `608ae27657690b44f18559a44f68b743e7c5604e`
- ONNX Runtime: `1.21.0`, C API, CPU provider, one intra-op thread
- Audio rate: `24,000 Hz` (pinned model config)

The ONNX bytes were extracted from the existing `egyptian-tts-onnx-verified` GitHub Actions artifact and hashed locally. The digest matches the recorded owner-supplied model digest and the pinned asset manifest.

## Frontend actually exercised

- Upstream `arzcs-1` frontend from the pinned source snapshot.
- The matching custom eSpeak-NG fork was built locally and the `arz` voice was verified present.
- Dizione source/data were used for Latin/English segments.
- Vocabulary size: 84 symbols.
- Voice IDs per the pinned model config: male `0`, female `1`.
- For the run on this worker, `ARZ_LEXICON=off` was set because the generated paradigm-dump initialization did not complete within the worker time budget. Therefore the shape-rule context fallback was used; contextual homograph/gender coverage is not complete.
- All three test utterances produced token/stress arrays of equal length, had BOS/EOS, stayed within token IDs 0–83 and stress IDs 0–2, and reported zero unknown phones.

## Texts and results

| Case | Tokens | Male WAV duration | Female WAV duration |
|---|---:|---:|---:|
| Greeting / Daghara introduction | 126 | 8.6827 s | 8.8640 s |
| Egyptian conversational sentence | 99 | 6.4320 s | 6.5707 s |
| English + Egyptian code-switch | 64 | 5.6000 s | 5.6640 s |

All six ONNX outputs passed finite-sample and non-zero-energy checks. The three source sentences were the supplied project test prompts:
1. `أهلاً يا أحمد، أنا دحروجة، مساعدتك الذكية. عامل إيه النهارده؟ خلينا نبدأ شغلنا ونحقق اللي بنخطط له.`
2. `أنا دلوقتي بقدر أتكلم معاك بالمصري، وأفهم كلامك، وأرد عليك بطريقة طبيعية.`
3. `Let's work together. يلا نكمل تطوير DRAK AI خطوة بخطوة.`

Inference wall time in this experiment included creating a fresh ONNX session for each case/voice; it is not a warm-session or phone benchmark. Observed times ranged from 0.3765 s to 0.6598 s on this cloud x86 CPU.

## Generated files

The WAV samples and combined male/female demos are delivered separately in the current ChatGPT conversation artifact. They are not committed to this repository:
- `dahrooga_egyptian_male_demo.wav`
- `dahrooga_egyptian_female_demo.wav`

## What this proves

- The exact pinned ONNX graph loads in ONNX Runtime CPU.
- The pinned text frontend can turn the three actual project sentences into compatible model token IDs and stress arrays (under the documented fallback configuration).
- ONNX inference for both speaker IDs returns finite, audible-waveform candidate tensors, which were encoded as PCM-16 WAV at 24 kHz.

## What this does NOT prove

- No human listening or native-speaker quality review has been recorded yet. Waveform validity is not proof of intelligible or natural Cairene speech.
- No PyTorch checkpoint comparison was run; the .pt checkpoint was not acquired.
- The generated-paradigm/context lexicon was disabled in this run, so ambiguous forms, gendered address and some contextual readings need full-reference follow-up.
- No inference on Android, ARM64, Android API 27, or the OPPO A3s was performed.
- No model, GPL-3.0 eSpeak binary/data, JNI bridge, or new voice feature was merged into the APK.
- This does not change app version 0.4.3 or its existing fallback voice selection.

## Next gated steps

1. Listen to both combined WAV files and judge Egyptian accent, clarity, pacing, and both speaker identities.
2. Re-run with the generated paradigm lexicon enabled and compare token IDs/stress for contextual cases.
3. Complete parity against the pinned Python frontend on the canonical 30-sentence corpus, including Arabic homographs, numbers, gender cues and English Dizione.
4. Compare ONNX waveform output with the exact PyTorch checkpoint when the checkpoint is available.
5. Only after owner review of the GPL-3.0 boundary and a successful reference result, proceed to isolated Android API-27/ARM64 inference work.
6. Measure on the physical OPPO A3s before describing the voice as usable on the target phone.

No Android files or app runtime dependencies were changed by this experiment.
