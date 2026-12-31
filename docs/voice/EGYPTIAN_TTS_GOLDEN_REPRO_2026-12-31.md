# Egyptian TTS — golden-IPA ONNX reproduction (2026-12-31)

Status: **engineering reproduction only. No listening test has been done. Egyptian speech is not ready.**
Nothing here is merged into the Android app, and no WAV or ONNX file is committed.

## 1. Model

| Item | Value |
|---|---|
| File | `tiny-voca-neural-egyptian-fp32.onnx` (owner-supplied, not replaced) |
| Size | 27,285,164 bytes |
| SHA-256 | `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64` (verified on the run host) |
| Upstream | `oddadmix/tiny-voca-neural-egyptian-code-switching`, revision `608ae27657690b44f18559a44f68b743e7c5604e` |
| Inputs | `tokens` int64 [1,n], `stress` int64 [1,n], `voice` int64 [1] (0 = male, 1 = female), `speed` float32 [1] |
| Output | `audio` float32, 24,000 Hz mono (rate from the upstream card; not stored in the ONNX file) |
| Runtime | onnxruntime CPU, 1 thread, memory arena disabled |

## 2. Data source

The input is the pinned reference golden, not a new frontend run:

- `app/src/test/resources/egyptian_arabic_ipa_golden.tsv.gz.b64` (on the `claude/egyptian-tts-step-1-architecture-2026-12-30` branch)
- Decoded TSV SHA-256: `4521464797be5299b181e114de9dda9172fba66b8a9fe5de7d1d65dd3d49ae5a`
- 30 cases (EG01–EG30), 48 Arabic runs, IPA column plus `word_phone_stress_vectors`

Token IDs come from `EgyptianSymbolInventory.kt` (84 symbols, parsed at runtime, not retyped). Mapping rules follow the Kotlin port in `EgyptianTextFrontend.kt`:

- primary stress `ˈ` → 1, secondary `ˌ` → 2, on vowels only
- `ː` after a consonant → gemination (repeated consonant token)
- `<sp>` between Arabic words; `,` (id 5) between runs (assumption from the port)
- an unknown phone fails the run; it is never replaced

## 3. Results

| Metric | Value |
|---|---|
| Cases | 30 (60 WAVs: male and female per case) |
| Arabic runs | 48 |
| Tokens per voice, total | 1,299 (min 15, max 88 per case) |
| Unknown phones | **0** |
| Sample rate / format | 24,000 Hz, mono, PCM16 |
| Durations | min 1.259 s, max 6.069 s, total 173.22 s across all 60 files |
| Determinism | two independent runs produced byte-identical WAVs (60/60) |

The per-file hashes are in `docs/voice/EGYPTIAN_TTS_GOLDEN_REPRO_2026-12-31.sha256`.

## 4. How the stress and phone mapping was checked

`tools/egyptian_tts/test_golden_stress.py` compares `tokenize_ipa()` with the golden:

- word count per row: all 48 match;
- phone count per word: all match, including `ː` gemination;
- per-phone primary stress: **1,080 of 1,080 phones match** (golden values: 891 × 0, 189 × 1);
- secondary stress (`ˌ` → 2): **not verified.** The golden contains no `ˌ`. The mapping is only checked for parity with the Kotlin port.
- phone identity: **not verified.** The golden uses its own phone labels (for example `ypQ`), not the 84-symbol inventory. Only segmentation and stress are checked against it.

## 5. Regenerate

```bash
# 1. decode the golden (from the branch above)
git show claude/egyptian-tts-step-1-architecture-2026-12-30:app/src/test/resources/egyptian_arabic_ipa_golden.tsv.gz.b64 \
  | base64 -d | gunzip > golden.tsv
# 2. check the model
sha256sum tiny-voca-neural-egyptian-fp32.onnx   # must be f3099dc0…a64
# 3. run the check (no model needed)
python3 -I tools/egyptian_tts/test_golden_stress.py
# 4. render one case (voice 0 = male, voice 1 = female)
python3 -I tools/egyptian_tts/golden_ipa_to_onnx.py tiny-voca-neural-egyptian-fp32.onnx golden.tsv EG01 out/
# 5. compare with the manifest (per-file hashes; run after step 4 for all 30 cases)
diff <(cd out && sha256sum *.wav | sort -k2) <(grep -v '^#' docs/voice/EGYPTIAN_TTS_GOLDEN_REPRO_2026-12-31.sha256)
```

## 6. What is still missing for the three owner sentences

The three sentences are **not** in the golden corpus:

1. «أهلاً يا أحمد، أنا دحروجة، مساعدتك الذكية. عامل إيه النهارده؟ خلينا نبدأ شغلنا ونحقق اللي بنخطط له.»
2. «أنا دلوقتي بقدر أتكلم معاك بالمصري، وأفهم كلامك، وأرد عليك بطريقة طبيعية.»
3. «Let's work together. يلا نكمل تطوير DRAK AI خطوة بخطوة.»

Producing them needs the full pinned frontend:

- Arabic → IPA with the pinned Cairene eSpeak-NG fork (`arz`, GPL-3.0, built outside the APK);
- English → Dizione G2P;
- the lexicon and homograph handling.

Blocked from this environment:

- the reference source archive (`espeak-ng-arz.tar.gz`, artifact `egyptian-tts-reference-source`, id 18278799492): the blob host returns HTTP 403 through the agent proxy;
- Hugging Face: not reachable from the sandbox;
- the owner's branch `work/egyptian-tts-real-audio-2026-12-31` describes six WAVs and a `REPORT.json` produced by the pinned frontend, but those tokens and WAVs are **not committed**, so they cannot be checked here.

Files needed to unblock (any one):

1. the reference source archive, or the decoded token/stress JSON for the three sentences;
2. the six WAVs and `REPORT.json` from that run, so the outputs can be compared hash by hash;
3. an allowlist entry for `productionresultssa7.blob.core.windows.net` in claude.ai Settings → Capabilities.

No token IDs were guessed for these sentences.

## 7. Open limits

- Nobody has listened to any file. Intelligibility and Egyptian accent are unverified.
- Phone identity is unverified against the reference (see §4).
- Secondary stress is unverified.
- The comma insertion between golden runs is an assumption from the Kotlin port.
- No ASR or word-error evaluation has been run.
- No OPPO A3s or API 27 test has been run. Host timings do not predict device performance.
- Android integration is blocked until owner listening review and the GPL frontend licence decision are both complete.
