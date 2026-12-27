# DRAK LLM: real Arabic training runs (experimental)

Run 1 (first part of the dump only) is described first; **run 2 (diversified data, section at the end) is the current result.**

Workflow run: https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695 (artifact `drak-llm-arabic-run`).
CPU only (GitHub-hosted runner), no paid service. Random initialisation, no pretrained or company weights.

## Data (human text, open licence)
- Source: Arabic Wikipedia database dump, first part file `arwiki-latest-pages-articles1.xml-p1p340838.bz2` (server Last-Modified 2026-12-01), retrieved 2026-12-26T18:02:50Z.
- Licence: CC BY-SA 4.0 (and GFDL). Attribution + ShareAlike apply to the text; whether ShareAlike reaches trained weights is a legal question for the owner. Weights are not published; they exist only as an Actions artifact.
- Only a prefix was downloaded: 5,373,952 compressed bytes, SHA-256 `bfc2e1520be6ae80554dbf1fd04b9ff1b7719d12a0f238325293cb260a6394d8`.
- 484 pages seen, 323 kept; cleaned text 12,024,552 bytes (UTF-8), SHA-256 `e404f6bc137214b86af207c11d61932c6fa4ebfd3a0b9552ecaaaa73138eda1a`; 16,480 unique paragraphs, 16 duplicates removed.
- Split by hash: train 15,823 / val 346 / test 311 paragraphs. Rejected sources: none. No model-generated or private text.
- Full record: `PROVENANCE.json` in the artifact.
- **Coverage limit:** the 323 articles are the earliest page ids of the dump (long articles on history/politics/geography). The corpus is narrow; it is not representative Arabic and contains no Egyptian dialect.

## Model and training
- Parameters 1,004,416; vocabulary 4000 (byte-level BPE trained on the corpus); d=128, 3 layers, 4 heads, ff 384, context 128.
- 8000 steps, batch 16 (about 16.4M training tokens), AdamW, warmup + cosine.
- Run in two stages on purpose: stopped at step 4000 (3037 s), then resumed with `--resume` to step 8000 (3186 s of logged time in total). The resume used the strict checkpoint/optimizer/RNG/signature check.
- Loss: 8.326 (step 0) -> 4.440 (step 7999). Stage 1 validation 4.851 (ppl 127.8) -> final validation 4.651 (perplexity 104.7).
- SHA-256: `latest.npz` `5252a58628007195b8df46eae6613f8194870bf636c3e2a87e2a2f78927891e5`; `tokenizer.json` `e8ed40adfca812d75bb3d1dbf4991e7e7c4dce281689d81379db19f37c438bd0`.
- Resume correctness is proven by `llm/tests/test_cli_resume_integration.py` (continuous vs interrupted+resumed: identical weights, AdamW moments, RNG, step, loss, samples), not by comparing this long run with a second one.

## Quality: weak, not an assistant
Samples (temperature 0.8):
- "السلام عليكم، فقد توجه من الخروج من البواقي والسلطان بمساعدات في حفل مرجعية الإخوان المسلمين في إسرائيل…"
- "القاهرة في الفترة من ديسمبر عام 1948. في عام 1976، استعادت الحكومة الاتحادية في عام 1936 إلى اتفاق الدفاع عن إسرائيل…"

The model has learned Arabic word forms, common phrases, and the style of encyclopedic sentences, but the sentences are
incoherent and factually meaningless. Perplexity ~105 is high; validation was not evaluated on reasoning, chat, or dialect.
It cannot answer questions, follow instructions, or hold a conversation. `usable_as_assistant` is `false`.
Reaching a useful assistant needs far more data and parameters, instruction/chat data with rights, and the EvalGate suites; none of that exists yet.
For on-device chat the practical path remains an open-weights model served locally (see LOCAL_MODEL_TERMUX.md), clearly labelled as not DRAK weights.

## Reproduce
`python3 llm/tools/prepare_arwiki.py work/data --max-mb 12`, then
`python3 -m drakllm.cli train-text work/data/manifest.json work/out --steps 8000 [--stop-at 4000]`, rerun with `--resume`.
Or edit `llm/ARABIC_TRAIN_TRIGGER` to rerun the workflow.


---

# Run 2 (current): diversified data, evaluation module

Why: run 1's text came only from the first page ids of one dump part (narrow topics). Run 2 samples prefixes of 6 evenly spaced dump parts.
Workflow run: https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52106353951 (artifact `drak-llm-arabic-run`, 181,858,238 bytes incl. checkpoints and corpus). Commit `06e1e89`.

## Data
- Parts (prefixes only): articles1 (p1p340838), articles3 (p1205739p2482315), articles4 (p2482316p3982315), articles6 (p7560733p9060732, p9060733p10560732, p10560733p10584132); retrieved 2026-12-27T12:10:11Z; licence CC BY-SA 4.0 (same ShareAlike caveat as run 1).
- 13,762,560 compressed bytes read; 26,825 pages seen, 4,685 kept; cleaned text 18,044,697 bytes, SHA-256 `3c4fac933f51e7f0b55016febaf8a41387831dcae599c05911f6a57da6e98695`; 32,850 unique paragraphs, 319 duplicates removed.
- Split: train 31,492 / val 703 / test 655 paragraphs. Per-part hashes in `PROVENANCE.json`.
- Still no Egyptian dialect, no dialogue, no instruction data: encyclopedic Modern Standard Arabic only.

## Training
- Same model: 1,004,416 parameters, vocab 4000 (retrained BPE on this corpus), 12,000 steps, batch 16.
- Two stages: stopped at step 6000 (4596 s), resumed to 12000 (4772 s logged). Loss 8.316 -> 4.384.
- Stage-1 validation ppl 128.2 -> final validation ppl 104.1.

## Evaluation (`drakllm/evaluate.py`, held-out)
| split | loss | perplexity | next-token top-1 | top-5 |
|---|---|---|---|---|
| validation | 4.645 | 104.1 | 20.0% | 37.4% |
| test | 4.620 | 101.5 | 20.2% | 37.4% |
- All weight tensors finite (no NaN/Inf); generation with a fixed seed is reproducible.
- SHA-256: `latest.npz` `ee0bd85535ec8590894110591003efdf8544b7e1ae78361f0a309c880a690992`; `tokenizer.json` `5c5a13b9555de07e23e79ac301de531dae7b495ae521a80ead42cd5a52286522`.

## Before vs after (same prompts, same seed)
- Before (random weights): byte/token noise, e.g. "السلام عليكماء، كوك مد مفهوماجراجر بينها مقر مقراضي…" with control characters and digits.
- After: grammatical-looking Arabic phrases, e.g. "القاهرة في منطقة تابعة ليلة القديسين. جاءت النزعة في عام 2003 إلى عام 2007. وقد اندلعت في البداية في عام 2002…", "اللغة العربية للبلاد. وفي عام 2009، تمارست المدينة على قطران من سوريا…".
- Verdict: the model learned Arabic morphology, function words and the date/sentence patterns of encyclopedia text. Sentences are still incoherent and unreliable ("تمارست", "قطران" next to "الهرسك"-style mixing seen in run 1); there is no knowledge, reasoning, or instruction following. Not an assistant (`usable_as_assistant=false`).

## Comparison with run 1
Validation perplexity is about the same (104.7 vs 104.1) although the data is now far more diverse and 1.5x larger, so the model generalises somewhat better per topic; but a 1M-parameter model is capacity-limited. Top-1 20% means 4 of 5 next tokens are wrong.

## Weaknesses and plan
1. Capacity: 1M parameters is a foundation proof, not a usable size. Next step is ~5-10M parameters (needs a faster trainer: NumPy CPU is ~0.4 s/step at 1M).
2. Data: add more licensed Arabic (other open corpora, licensed dialect text) and a pretraining/SFT/eval separation with rights records; model-generated answers stay review-only candidates.
3. SFT: a rights-cleared instruction set must exist before any "answer questions / summarise" claim; EvalGate suites must pass before activation.
4. Integration: weights are not in the APK; they are served through the OpenAI-compatible server path only after the evaluation gates pass.
