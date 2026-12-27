# DRAK LLM: first real Arabic training run (experimental)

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
